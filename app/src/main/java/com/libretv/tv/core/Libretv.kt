package com.libretv.tv.core

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * LibreTV JNI 引擎入口。
 *
 * so 内部以 axum Router 作为进程内分发器，不监听端口、不依赖 HTTP。
 * 所有业务调用形如 call(method, paramsJson) → { status, body }。
 */
object Libretv {

    init {
        System.loadLibrary("libretv")
    }

    /** 引擎是否初始化成功 */
    @Volatile
    var ready: Boolean = false
        private set

    /** 初始化引擎。dataDir 传 context.filesDir.absolutePath。 */
    fun init(dataDir: String): Boolean = try {
        val raw = nativeInit(dataDir)
        val resp = parseEnvelope(raw)
        ready = resp?.optInt("status") == 200
        Log.i(TAG, "引擎初始化: ready=$ready body=${resp?.optString("body")}")
        ready
    } catch (t: Throwable) {
        Log.e(TAG, "引擎初始化失败", t)
        false
    }

    /**
     * 通用业务调用。params 为 map，会序列化成 JSON 对象。
     * 以下划线开头的键是内部标记：_section（数据分区）、_stream（是否 NDJSON 流）。
     */
    fun call(method: String, params: Map<String, Any?> = emptyMap()): CallResult {
        if (!ready) return CallResult.error("引擎未初始化")
        return try {
            val json = JSONObject()
            params.forEach { (k, v) -> json.put(k, v) }
            val raw = nativeCall(method, json.toString())
            parseEnvelope(raw)?.let {
                CallResult(it.optInt("status"), it.optString("body"))
            } ?: CallResult.error("JNI 返回格式错误")
        } catch (t: Throwable) {
            Log.e(TAG, "call($method) 失败", t)
            CallResult.error(t.message ?: "未知错误")
        }
    }

    /** 解析 NDJSON（多行 JSON），坏行跳过。 */
    fun parseNdjson(body: String, onEvent: (JSONObject) -> Unit) {
        body.lineSequence().forEach { line ->
            val text = line.trim()
            if (text.isEmpty()) return@forEach
            try {
                onEvent(JSONObject(text))
            } catch (_: Exception) {
                // 坏行跳过
            }
        }
    }

    // ---- 视频流（供 Media3 DataSource 调用） ----

    fun streamOpen(url: String, headers: Map<String, String>): Long = try {
        val json = JSONObject()
        headers.forEach { (k, v) -> json.put(k, v) }
        nativeStreamOpen(url, json.toString())
    } catch (t: Throwable) {
        Log.e(TAG, "streamOpen 失败", t)
        0L
    }

    fun streamRead(handle: Long, buffer: ByteArray, offset: Int, length: Int): Int =
        if (handle <= 0) -1 else nativeStreamRead(handle, buffer, offset, length)

    fun streamClose(handle: Long) {
        if (handle > 0) nativeStreamClose(handle)
    }

    private fun parseEnvelope(raw: String?): JSONObject? = try {
        if (raw.isNullOrBlank()) null else JSONObject(raw)
    } catch (_: Exception) {
        null
    }

    data class CallResult(val status: Int, val body: String) {
        val ok: Boolean get() = status in 200..299
        fun asJson(): JSONObject? = try { JSONObject(body) } catch (_: Exception) { null }
        fun asJsonArray(): JSONArray? = try { JSONArray(body) } catch (_: Exception) { null }

        companion object {
            fun error(msg: String) = CallResult(0, JSONObject().put("error", msg).toString())
        }
    }

    private external fun nativeInit(dataDir: String): String
    private external fun nativeCall(method: String, params: String): String
    private external fun nativeStreamOpen(url: String, headers: String): Long
    private external fun nativeStreamRead(handle: Long, buffer: ByteArray, offset: Int, length: Int): Int
    private external fun nativeStreamClose(handle: Long)

    private const val TAG = "LibretvJNI"
}
