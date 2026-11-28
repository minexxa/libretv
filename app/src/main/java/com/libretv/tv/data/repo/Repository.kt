package com.libretv.tv.data.repo

import com.libretv.tv.core.Libretv
import com.libretv.tv.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 统一数据仓库。所有能力都经 JNI 直调 Rust 引擎，不经过 HTTP。
 */
object Repository {

    // ---------- 状态与默认配置 ----------

    data class Status(
        val version: String,
        val defaultSources: List<SourceConfig>,
        val defaultLiveSources: List<SourceConfig>,
        val defaultSubscriptions: List<String>,
        val defaultRecommendSource: String?,
    )

    suspend fun status(): Status = withContext(Dispatchers.Default) {
        val body = Libretv.call("status").asJson() ?: JSONObject()
        Status(
            version = body.optString("version"),
            defaultSources = parseSources(body.optJSONArray("defaultSources")),
            defaultLiveSources = parseSources(body.optJSONArray("defaultLiveSources")),
            defaultSubscriptions = (0 until (body.optJSONArray("defaultSubscriptions")?.length() ?: 0))
                .mapNotNull { i ->
                    body.optJSONArray("defaultSubscriptions")?.opt(i)?.let { v ->
                        if (v is String) v else (v as? JSONObject)?.optString("url")
                    }
                }.filter { it.isNotEmpty() },
            defaultRecommendSource = body.optString("defaultRecommendSource").takeIf { it.isNotEmpty() },
        )
    }

    private fun parseSources(arr: JSONArray?): List<SourceConfig> =
        (0 until (arr?.length() ?: 0)).mapNotNull { i -> arr?.optJSONObject(i)?.let { SourceConfig.fromJson(it) } }

    // ---------- 点播：搜索 / 详情 / 探活 ----------

    /** 聚合搜索。onSource 逐源回调（NDJSON source 事件），返回最终聚合结果。 */
    suspend fun search(
        wd: String,
        sources: List<SourceConfig>,
        filterAdult: Boolean = false,
        onSource: ((JSONObject) -> Unit)? = null,
    ): List<VideoItem> = withContext(Dispatchers.Default) {
        val params = mutableMapOf<String, Any?>(
            "wd" to wd,
            "sources" to JSONArray(sources.map { it.toJson() }).toString(),
            "filterAdult" to filterAdult,
        )
        // sources 作为 JSON 字符串传入，Rust 侧 axum Json<SearchRequest> 期待数组，
        // 这里用特殊处理：nativeCall 会把字符串值直接作为 JSON 值写入
        params["sources"] = JSONArray(sources.map { it.toJson() })
        if (onSource != null) params["_stream"] = true
        val resp = Libretv.call("search", params)
        var finalList: JSONArray? = null
        if (onSource != null && resp.ok) {
            Libretv.parseNdjson(resp.body) { event ->
                when (event.optString("type")) {
                    "source" -> onSource(event)
                    "done" -> finalList = event.optJSONArray("list")
                }
            }
        } else {
            finalList = resp.asJson()?.optJSONArray("list")
        }
        (0 until (finalList?.length() ?: 0)).mapNotNull { i -> finalList?.optJSONObject(i)?.let { VideoItem.fromJson(it) } }
    }

    suspend fun detail(id: String, source: SourceConfig): VideoDetail? = withContext(Dispatchers.Default) {
        val resp = Libretv.call("detail", mapOf(
            "id" to id,
            "source" to source.toJson().toString(),
        ))
        resp.asJson()?.let { VideoDetail.fromJson(it) }
    }

    suspend fun testSource(url: String): Result<Int> = withContext(Dispatchers.Default) {
        val resp = Libretv.call("sourceTest", mapOf("url" to url))
        val json = resp.asJson()
        when {
            json?.optBoolean("ok") == true -> Result.success(json.optInt("count"))
            else -> Result.failure(Exception(json?.optString("error") ?: resp.body))
        }
    }

    // ---------- 推荐 ----------

    suspend fun douban(type: String = "movie", tag: String = "热门", pageStart: Int = 0, pageSize: Int = 20): List<RecommendItem> =
        withContext(Dispatchers.Default) {
            val resp = Libretv.call("douban", mapOf(
                "type" to type, "tag" to tag,
                "pageStart" to pageStart, "pageSize" to pageSize,
            ))
            val items = resp.asJson()?.optJSONArray("items")
            (0 until (items?.length() ?: 0)).mapNotNull { i -> items?.optJSONObject(i)?.let { RecommendItem.fromJson(it) } }
        }

    suspend fun bangumi(): JSONObject? = withContext(Dispatchers.Default) {
        Libretv.call("bangumi").asJson()
    }

    suspend fun hotList(id: String): List<RecommendItem> = withContext(Dispatchers.Default) {
        val resp = Libretv.call("hotList", mapOf("id" to id))
        val items = resp.asJson()?.optJSONArray("items")
        (0 until (items?.length() ?: 0)).mapNotNull { i -> items?.optJSONObject(i)?.let { RecommendItem.fromJson(it) } }
    }

    // ---------- 直播 ----------

    suspend fun livePlaylist(url: String, force: Boolean = false): List<LiveChannel> = withContext(Dispatchers.Default) {
        val resp = Libretv.call("livePlaylist", mapOf("url" to url, "force" to force))
        val channels = resp.asJson()?.optJSONArray("channels")
        (0 until (channels?.length() ?: 0)).mapNotNull { i -> channels?.optJSONObject(i)?.let { LiveChannel.fromJson(it) } }
    }

    suspend fun liveEpg(epgUrl: String, channel: String, force: Boolean = false): List<EpgProgram> =
        withContext(Dispatchers.Default) {
            val resp = Libretv.call("liveEpg", mapOf("url" to epgUrl, "channel" to channel, "force" to force))
            val programs = resp.asJson()?.optJSONArray("epgs")
            (0 until (programs?.length() ?: 0)).mapNotNull { i -> programs?.optJSONObject(i)?.let { EpgProgram.fromJson(it) } }
        }

    /** 批量探活。onResult 逐条回调（NDJSON 流）。 */
    suspend fun liveProbe(urls: List<String>, onResult: ((JSONObject) -> Unit)? = null): List<JSONObject> =
        withContext(Dispatchers.Default) {
            val params = mutableMapOf<String, Any?>("urls" to JSONArray(urls))
            if (onResult != null) params["_stream"] = true
            val resp = Libretv.call("liveProbe", params)
            val results = mutableListOf<JSONObject>()
            if (onResult != null && resp.ok) {
                Libretv.parseNdjson(resp.body) { event ->
                    onResult(event); results.add(event)
                }
            } else {
                val arr = resp.asJson()?.optJSONArray("results")
                (0 until (arr?.length() ?: 0)).forEach { i -> arr?.optJSONObject(i)?.let { results.add(it) } }
            }
            results
        }

    // ---------- 源管理 ----------

    suspend fun fetchSourceList(url: String): JSONObject? = withContext(Dispatchers.Default) {
        Libretv.call("sourceList", mapOf("url" to url)).asJson()
    }

    suspend fun publish(payload: JSONObject): JSONObject? = withContext(Dispatchers.Default) {
        // payload 作为整体 body，用 _body 标记
        Libretv.call("publish", mapOf("_body" to payload.toString())).asJson()
    }

    suspend fun quality(items: JSONArray, onResult: ((JSONObject) -> Unit)? = null) = withContext(Dispatchers.Default) {
        val params = mutableMapOf<String, Any?>("items" to items)
        if (onResult != null) params["_stream"] = true
        val resp = Libretv.call("quality", params)
        if (onResult != null && resp.ok) {
            Libretv.parseNdjson(resp.body) { event ->
                if (!event.optBoolean("ping")) onResult(event)
            }
        }
    }

    // ---------- 历史（Rust SQLite） ----------

    suspend fun loadHistory(): List<HistoryItem> = withContext(Dispatchers.Default) {
        val resp = Libretv.call("dataAll")
        val sections = resp.asJson()?.optJSONObject("sections")
        val hist = sections?.optJSONObject("history") ?: return@withContext emptyList()
        hist.keys().asSequence().mapNotNull { key ->
            hist.optJSONObject(key)?.let { HistoryItem.fromJson(key, it) }
        }.sortedByDescending { it.updatedAt }.toList()
    }

    suspend fun saveHistory(item: HistoryItem) = withContext(Dispatchers.Default) {
        val items = JSONObject().put(item.key, item.toJson())
        Libretv.call("dataUpsert", mapOf("_section" to "history", "items" to items.toString()))
    }

    suspend fun deleteHistory(key: String) = withContext(Dispatchers.Default) {
        Libretv.call("dataRemove", mapOf("_section" to "history", "keys" to JSONArray(listOf(key)).toString()))
    }

    suspend fun clearHistory() = withContext(Dispatchers.Default) {
        Libretv.call("dataRemove", mapOf("_section" to "history"))
    }

    /** 设置快照存在 settings 分区的 "app" key 下 */
    suspend fun loadSettings(): JSONObject = withContext(Dispatchers.Default) {
        val resp = Libretv.call("dataAll")
        val sections = resp.asJson()?.optJSONObject("sections")
        sections?.optJSONObject("settings")?.optJSONObject("app") ?: JSONObject()
    }

    /**
     * 启动时加载已保存的源。settings.app 里的 sources / liveSources 是导入的源；
     * 若为空则由调用方回退到 status() 的预置默认源。
     */
    suspend fun loadSources(): Pair<List<SourceConfig>, List<SourceConfig>> = withContext(Dispatchers.Default) {
        val s = loadSettings()
        val vod = parseSources(s.optJSONArray("sources"))
        val live = parseSources(s.optJSONArray("liveSources"))
        vod to live
    }

    suspend fun saveSettings(settings: JSONObject) = withContext(Dispatchers.Default) {
        val items = JSONObject().put("app", settings)
        Libretv.call("dataUpsert", mapOf("_section" to "settings", "items" to items.toString()))
    }
}
