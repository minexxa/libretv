package com.libretv.tv.data.model

import org.json.JSONObject

/** 数据源配置 */
data class SourceConfig(
    val key: String,
    val name: String,
    val url: String,
    val detail: String? = null,
    val epg: String? = null,
    val isAdult: Boolean = false,
    /** 是否启用；停用的源不参与搜索/直播/推荐。旧数据缺省视为启用。 */
    val enabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key); put("name", name); put("url", url)
        detail?.let { put("detail", it) }
        epg?.let { put("epg", it) }
        put("isAdult", isAdult)
        put("enabled", enabled)
    }

    companion object {
        fun fromJson(o: JSONObject) = SourceConfig(
            key = o.optString("key"),
            name = o.optString("name"),
            url = o.optString("url"),
            detail = o.optString("detail").takeIf { it.isNotEmpty() },
            epg = o.optString("epg").takeIf { it.isNotEmpty() },
            isAdult = o.optBoolean("isAdult"),
            // 兼容旧数据：没有 enabled 字段时按启用处理
            enabled = if (o.has("enabled")) o.optBoolean("enabled", true) else true,
        )
    }
}

/**
 * 搜索结果条目 —— 对齐 cms.rs::parse_search_list 输出：
 * sourceKey / sourceName / vodId / name / sourceUrl / pic / typeName / year / area / remarks
 */
data class VideoItem(
    val vodId: String,
    val name: String,
    val sourceKey: String,
    val sourceName: String = "",
    val sourceUrl: String = "",
    val pic: String? = null,
    val typeName: String? = null,
    val year: String? = null,
    val area: String? = null,
    val remarks: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject) = VideoItem(
            vodId = o.optString("vodId"),
            name = o.optString("name"),
            sourceKey = o.optString("sourceKey"),
            sourceName = o.optString("sourceName"),
            sourceUrl = o.optString("sourceUrl"),
            pic = o.optString("pic").takeIf { it.isNotEmpty() },
            typeName = o.optString("typeName").takeIf { it.isNotEmpty() },
            year = o.optString("year").takeIf { it.isNotEmpty() },
            area = o.optString("area").takeIf { it.isNotEmpty() },
            remarks = o.optString("remarks").takeIf { it.isNotEmpty() },
        )
    }
}

/** 详情 —— 对齐 cms.rs::parse_detail：{ episodes: [url...], videoInfo: {...} } */
data class VideoDetail(
    val sourceKey: String,
    val sourceName: String,
    val sourceUrl: String,
    val title: String,
    val cover: String?,
    val desc: String?,
    val typeName: String?,
    val year: String?,
    val area: String?,
    val director: String?,
    val actor: String?,
    val remarks: String?,
    /** 播放地址列表（按 $ 或 # 分集已在 Rust 展开） */
    val episodes: List<String>,
) {
    companion object {
        fun fromJson(o: JSONObject): VideoDetail {
            val info = o.optJSONObject("videoInfo") ?: JSONObject()
            val eps = o.optJSONArray("episodes")
            return VideoDetail(
                sourceKey = info.optString("sourceKey"),
                sourceName = info.optString("sourceName"),
                sourceUrl = info.optString("sourceUrl"),
                title = info.optString("title"),
                cover = info.optString("cover").takeIf { it.isNotEmpty() },
                desc = info.optString("desc").takeIf { it.isNotEmpty() },
                typeName = info.optString("typeName").takeIf { it.isNotEmpty() },
                year = info.optString("year").takeIf { it.isNotEmpty() },
                area = info.optString("area").takeIf { it.isNotEmpty() },
                director = info.optString("director").takeIf { it.isNotEmpty() },
                actor = info.optString("actor").takeIf { it.isNotEmpty() },
                remarks = info.optString("remarks").takeIf { it.isNotEmpty() },
                episodes = (0 until (eps?.length() ?: 0)).mapNotNull { eps?.optString(it)?.takeIf { s -> s.isNotEmpty() } },
            )
        }
    }
}

/** 直播频道 —— 对齐 live.rs 解析 M3U 输出 */
data class LiveChannel(
    val name: String,
    val url: String,
    val group: String = "",
    val tvgId: String? = null,
    val logo: String? = null,
    val epgUrl: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject) = LiveChannel(
            name = o.optString("name"),
            url = o.optString("url"),
            group = o.optString("group"),
            tvgId = o.optString("tvgId").takeIf { it.isNotEmpty() },
            logo = o.optString("logo").takeIf { it.isNotEmpty() },
            epgUrl = o.optString("epg").takeIf { it.isNotEmpty() },
        )
    }
}

/** EPG 节目 */
data class EpgProgram(
    val title: String,
    val start: String,
    val end: String,
    val description: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject) = EpgProgram(
            title = o.optString("title"),
            start = o.optString("start"),
            end = o.optString("end"),
            description = o.optString("description").takeIf { it.isNotEmpty() },
        )
    }
}

/** 历史记录（Rust SQLite 的 history 分区，value 为 JSON） */
data class HistoryItem(
    val key: String,
    val title: String,
    val sourceKey: String,
    val cover: String? = null,
    val vodId: String? = null,
    val episodeUrl: String? = null,
    val episodeIndex: Int = 0,
    val episodeName: String? = null,
    val position: Long = 0L,
    val duration: Long = 0L,
    val updatedAt: Long = 0L,
) {
    companion object {
        fun fromJson(key: String, o: JSONObject) = HistoryItem(
            key = key, title = o.optString("title"), sourceKey = o.optString("sourceKey"),
            cover = o.optString("cover").takeIf { it.isNotEmpty() },
            vodId = o.optString("vodId").takeIf { it.isNotEmpty() },
            episodeUrl = o.optString("episodeUrl").takeIf { it.isNotEmpty() },
            episodeIndex = o.optInt("episodeIndex"),
            episodeName = o.optString("episodeName").takeIf { it.isNotEmpty() },
            position = o.optLong("position"), duration = o.optLong("duration"),
            updatedAt = o.optLong("updatedAt"),
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title); put("sourceKey", sourceKey)
        cover?.let { put("cover", it) }; vodId?.let { put("vodId", it) }
        episodeUrl?.let { put("episodeUrl", it) }
        put("episodeIndex", episodeIndex); episodeName?.let { put("episodeName", it) }
        put("position", position)
        put("duration", duration); put("updatedAt", updatedAt)
    }
}

/** 推荐影片 —— 对齐 recommend.rs 输出 { items: [...] } */
data class RecommendItem(
    val id: String,
    val title: String,
    val cover: String? = null,
    val rating: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject) = RecommendItem(
            id = o.optString("id"),
            title = o.optString("title"),
            cover = o.optString("cover").takeIf { it.isNotEmpty() },
            rating = o.optString("rating").takeIf { it.isNotEmpty() },
        )
    }
}
