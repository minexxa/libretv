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
 *
 * 剧集上下文：play() 可传入完整 episodes 列表 + 当前索引，播放页据此支持
 * 上集/下集切换；直播传空列表，此时不提供切集能力。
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

    /** 剧集信息：当前索引（从 0 起）与总数，供界面显示「第 X / Y 集」。 */
    data class EpisodeInfo(val index: Int, val total: Int, val title: String)
    private val _episodeInfo = MutableStateFlow(EpisodeInfo(0, 0, ""))
    val episodeInfo: StateFlow<EpisodeInfo> = _episodeInfo.asStateFlow()

    private val jniFactory = JniDataSource.Factory()

    private var currentTitle = ""
    private var currentIsLive = false
    private var episodes: List<String> = emptyList()
    private var episodeIndex: Int = 0
    private var baseTitle: String = ""

    /** 切集回调：通知上层记录历史（index, url, 标题）。 */
    var onEpisodeChanged: ((Int, String, String) -> Unit)? = null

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

    /**
     * 播放媒体流。url 可为 m3u8 / mp4 / ts，全部经 JNI 代理。
     * episodes/episodeIndex/baseTitle 用于点播剧集切换；直播传空列表即可。
     */
    fun play(
        url: String,
        title: String = "",
        referer: String? = null,
        isLive: Boolean = false,
        episodes: List<String> = emptyList(),
        episodeIndex: Int = 0,
        baseTitle: String = "",
    ) {
        if (!Libretv.ready) {
            _state.value = PlaybackState.Error("引擎未初始化")
            return
        }
        this.episodes = episodes
        this.baseTitle = baseTitle.ifEmpty { title }
        currentIsLive = isLive
        this.episodeIndex = if (episodes.isEmpty()) 0 else episodeIndex.coerceIn(episodes.indices)

        JniDataSource.defaultHeaders = buildMap {
            referer?.let { put("referer", it) }
            put("user-agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36")
        }

        // 有剧集列表时以纠正后的索引取播放地址（直播/单集回退到传入 url）
        val startUrl = episodes.getOrNull(this.episodeIndex) ?: url
        prepareAndPlay(startUrl, title)
    }

    private fun prepareAndPlay(url: String, title: String) {
        currentTitle = title
        _episodeInfo.value = EpisodeInfo(
            index = episodeIndex,
            total = episodes.size,
            title = if (episodes.size > 1) "$baseTitle · 第${episodeIndex + 1}集" else baseTitle,
        )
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

    /** 切到指定集（仅点播多集时有效）。 */
    fun playEpisode(index: Int) {
        if (episodes.isEmpty() || index !in episodes.indices || index == episodeIndex) return
        episodeIndex = index
        val url = episodes[index]
        val title = if (episodes.size > 1) "$baseTitle · 第${index + 1}集" else baseTitle
        prepareAndPlay(url, title)
        onEpisodeChanged?.invoke(index, url, title)
    }

    fun nextEpisode() = playEpisode(episodeIndex + 1)
    fun prevEpisode() = playEpisode(episodeIndex - 1)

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

    fun showControls() { _controlsVisible.value = true }
    fun hideControls() { _controlsVisible.value = false }

    fun updateProgress() {
        _progress.value = Progress(exoPlayer.currentPosition, exoPlayer.duration)
    }

    override fun onCleared() {
        exoPlayer.release()
        super.onCleared()
    }
}
