package com.mytv.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.mytv.core.Libretv
import java.io.IOException

/**
 * Media3 DataSource，字节来源直接走 JNI 读取 Rust 的 reqwest 流。
 *
 * 覆盖点播分片、m3u8、直播流：
 * - ExoPlayer 在 Java 层解析 HLS 清单，每个分片/Key 都会走本 DataSource
 * - Rust 侧负责 SSRF 校验、逐跳重定向、Header 透传（Referer / UA / Range）
 *
 * 由于 JNI read 是同步阻塞的，读取动作放在调用方线程（ExoPlayer 的加载线程），
 * 不额外开线程，避免与 ExoPlayer 的 Buffer 管理竞争。
 */
@UnstableApi
class JniDataSource : BaseDataSource(false) {

    private var handle: Long = 0L
    private var uri: android.net.Uri? = null
    private var opened = false
    private var bytesRead = 0L
    private var headers: Map<String, String> = emptyMap()

    /** 全局默认请求头（播放时可设置 Referer / UA） */
    companion object {
        @Volatile
        var defaultHeaders: Map<String, String> = emptyMap()

        private const val TAG = "JniDataSource"
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        headers = defaultHeaders.toMutableMap().apply {
            // Media3 1.4+ 移除了 DataSpec.userAgent；自定义头在 httpHeaders 中，UA 由 defaultHeaders 提供
            dataSpec.httpHeaders.forEach { (k, v) -> putIfAbsent(k, v) }
            // Range 支持：ExoPlayer seek 时会带 Range 头
            if (dataSpec.position > 0 && dataSpec.length != C.LENGTH_UNSET.toLong()) {
                putIfAbsent("range", "bytes=${dataSpec.position}-${dataSpec.position + dataSpec.length - 1}")
            }
        }.filterValues { it.isNotEmpty() }

        handle = Libretv.streamOpen(dataSpec.uri.toString(), headers)
        if (handle <= 0L) {
            throw IOException("JNI 打开流失败: ${dataSpec.uri}")
        }
        opened = true
        bytesRead = 0L
        transferStarted(dataSpec)
        // 流长度未知（直播/分片均可能是 chunked），返回 C.LENGTH_UNSET
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!opened || handle <= 0L) return C.RESULT_END_OF_INPUT
        if (length == 0) return 0

        val n = Libretv.streamRead(handle, buffer, offset, length)
        if (n < 0) {
            transferEnded()
            return C.RESULT_END_OF_INPUT
        }
        bytesRead += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): android.net.Uri? = uri

    override fun close() {
        if (handle > 0L) {
            Libretv.streamClose(handle)
            handle = 0L
        }
        if (opened) {
            opened = false
            transferEnded()
        }
        uri = null
    }

    /** DataSource.Factory 供 ExoPlayer 内部多次创建实例 */
    class Factory : androidx.media3.datasource.DataSource.Factory {
        @UnstableApi
        override fun createDataSource(): JniDataSource = JniDataSource()
    }
}
