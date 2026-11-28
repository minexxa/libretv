package com.libretv.tv.player

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.libretv.tv.core.Libretv
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 播放器状态 */
sealed interface PlaybackState {
    data object Idle : PlaybackState
    data object Loading : PlaybackState
    data class Ready(val title: String, val isLive: Boolean) : PlaybackState
    data class Error(val message: String) : PlaybackState
}

/**
 * 统一播放器：点播与直播共用一个 ExoPlayer 实例。
 * 所有网络字节经 JniDataSource ← JNI ← Rust reqwest 拉取，不依赖本地 HTTP。
 */
@UnstableApi
class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _controlsVisible = MutableStateFlow(false)
    val controlsVisible: StateFlow<Boolean> = _controlsVisible.asStateFlow()

    data class Progress(val position: Long, val duration: Long)
    private val _progress = MutableStateFlow(Progress(0, 0))
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val jniFactory = JniDataSource.Factory()

    private var currentTitle = ""
    private var currentIsLive = false

    val exoPlayer: ExoPlayer by lazy {
        ExoPlayer.Builder(application)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> _state.value = PlaybackState.Loading
                            Player.STATE_READY ->
                                _state.value = PlaybackState.Ready(currentTitle, currentIsLive)
                            Player.STATE_ENDED -> _state.value = PlaybackState.Idle
                            else -> Unit
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        _state.value = PlaybackState.Error(error.message ?: "播放失败")
                    }
                })
            }
    }

    /** 播放媒体流。url 可为 m3u8 / mp4 / ts，全部经 JNI 代理。 */
    fun play(url: String, title: String = "", referer: String? = null, isLive: Boolean = false) {
        if (!Libretv.ready) {
            _state.value = PlaybackState.Error("引擎未初始化")
            return
        }
        JniDataSource.defaultHeaders = buildMap {
            referer?.let { put("referer", it) }
            put("user-agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36")
        }

        currentTitle = title
        currentIsLive = isLive
        val uri = android.net.Uri.parse(url)
        val mediaSource: MediaSource = if (url.contains(".m3u8", ignoreCase = true)) {
            HlsMediaSource.Factory(jniFactory).createMediaSource(MediaItem.fromUri(uri))
        } else {
            ProgressiveMediaSource.Factory(jniFactory).createMediaSource(MediaItem.fromUri(uri))
        }

        _state.value = PlaybackState.Loading
        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.prepare()
        exoPlayer.play()
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
    }

    fun seekBy(deltaMs: Long) {
        if (exoPlayer.isCurrentMediaItemSeekable) {
            val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0, exoPlayer.duration)
            exoPlayer.seekTo(target)
        }
    }

    fun toggleControls() {
        _controlsVisible.value = !_controlsVisible.value
    }

    fun updateProgress() {
        _progress.value = Progress(exoPlayer.currentPosition, exoPlayer.duration)
    }

    override fun onCleared() {
        exoPlayer.release()
        super.onCleared()
    }

    suspend fun probeQuality(items: org.json.JSONArray, onResult: (org.json.JSONObject) -> Unit) {
        Repository.quality(items, onResult)
    }
}
