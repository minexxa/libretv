package com.libretv.tv.player

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.libretv.tv.core.Libretv
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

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
 * 画质角标：按 source + vodId 异步探测整片最高分辨率（Rust quality 接口）。
 * 续播：play() 传入 resumePositionMs，就绪后 seek 并显示提示。
 * 进度落盘：每推进 5 秒回调 onProgressSnapshot，由上层写入 Rust SQLite。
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

    /** 完整剧集地址列表（侧栏选集用）。 */
    private val _episodeUrls = MutableStateFlow<List<String>>(emptyList())
    val episodeUrls: StateFlow<List<String>> = _episodeUrls.asStateFlow()

    /** 整片画质角标（如 1080P），空串表示未探测到。 */
    private val _qualityLabel = MutableStateFlow("")
    val qualityLabel: StateFlow<String> = _qualityLabel.asStateFlow()

    /** 续播提示文字，空串表示不显示。 */
    private val _resumeHint = MutableStateFlow("")
    val resumeHint: StateFlow<String> = _resumeHint.asStateFlow()

    private val jniFactory = JniDataSource.Factory()

    private var currentTitle = ""
    private var currentIsLive = false
    private var episodes: List<String> = emptyList()
    private var episodeIndex: Int = 0
    private var baseTitle: String = ""

    // 画质探测所需的源信息
    private var probeSourceKey = ""
    private var probeVodId = ""
    private var probeSourceUrl = ""
    private var probeSourceDetail = ""

    private var pendingResumeMs = 0L
    private var lastSnapshotPos = 0L

    /** 切集回调：通知上层记录历史（index, url, 标题）。 */
    var onEpisodeChanged: ((Int, String, String) -> Unit)? = null
    /** 进度落盘回调（position, duration ms），由上层写 SQLite。 */
    var onProgressSnapshot: ((Long, Long) -> Unit)? = null

    val exoPlayer: ExoPlayer by lazy {
        ExoPlayer.Builder(application)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> _state.value = PlaybackState.Loading
                            Player.STATE_READY -> {
                                _state.value = PlaybackState.Ready(currentTitle, currentIsLive)
                                if (pendingResumeMs > 0 && exoPlayer.duration > 0) {
                                    val target = pendingResumeMs.coerceIn(0, exoPlayer.duration)
                                    if (target > 0) {
                                        exoPlayer.seekTo(target)
                                        _resumeHint.value = "已从 ${formatTime(target)} 继续播放"
                                    }
                                    pendingResumeMs = 0
                                }
                            }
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
     */
    fun play(
        url: String,
        title: String = "",
        referer: String? = null,
        isLive: Boolean = false,
        episodes: List<String> = emptyList(),
        episodeIndex: Int = 0,
        baseTitle: String = "",
        sourceKey: String = "",
        vodId: String = "",
        sourceUrl: String = "",
        sourceDetail: String = "",
        resumePositionMs: Long = 0L,
    ) {
        if (!Libretv.ready) {
            _state.value = PlaybackState.Error("引擎未初始化")
            return
        }
        this.episodes = episodes
        this.baseTitle = baseTitle.ifEmpty { title }
        currentIsLive = isLive
        this.episodeIndex = if (episodes.isEmpty()) 0 else episodeIndex.coerceIn(episodes.indices)
        _episodeUrls.value = episodes
        pendingResumeMs = if (!isLive) resumePositionMs.coerceAtLeast(0) else 0
        lastSnapshotPos = 0
        _resumeHint.value = ""
        _qualityLabel.value = ""

        probeSourceKey = sourceKey
        probeVodId = vodId
        probeSourceUrl = sourceUrl
        probeSourceDetail = sourceDetail

        JniDataSource.defaultHeaders = buildMap {
            referer?.let { put("referer", it) }
            put("user-agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36")
        }

        val startUrl = episodes.getOrNull(this.episodeIndex) ?: url
        prepareAndPlay(startUrl, title)
        probeQuality()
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

    /** 探测整片画质（Rust quality 要求 item 含 source + id）。 */
    private fun probeQuality() {
        if (probeSourceKey.isEmpty() || probeVodId.isEmpty() || probeSourceUrl.isEmpty()) return
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val src = JSONObject().apply {
                    put("key", probeSourceKey)
                    put("url", probeSourceUrl)
                    if (probeSourceDetail.isNotEmpty()) put("detail", probeSourceDetail)
                }
                val item = JSONObject().put("source", src).put("id", probeVodId)
                Repository.quality(JSONArray().put(item)) { result ->
                    val h = result.optInt("height")
                    if (h > 0) {
                        _qualityLabel.value = when {
                            h >= 1080 -> "1080P"
                            h >= 720 -> "720P"
                            h >= 480 -> "480P"
                            else -> "标清"
                        }
                    }
                }
            } catch (_: Exception) {
                // 画质探测失败不影响播放
            }
        }
    }

    /** 切到指定集（仅点播多集时有效）。 */
    fun playEpisode(index: Int) {
        if (episodes.isEmpty() || index !in episodes.indices || index == episodeIndex) return
        flushProgress()
        lastSnapshotPos = 0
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
    fun clearResumeHint() { _resumeHint.value = "" }

    fun updateProgress() {
        val pos = exoPlayer.currentPosition
        val dur = exoPlayer.duration
        _progress.value = Progress(pos, dur)
        if (!currentIsLive && dur > 0 && abs(pos - lastSnapshotPos) >= 5000) {
            lastSnapshotPos = pos
            onProgressSnapshot?.invoke(pos, dur)
        }
    }

    /** 立即落盘一次进度（退出播放器时调用）。 */
    fun flushProgress() {
        if (!currentIsLive && exoPlayer.duration > 0 && exoPlayer.currentPosition > 0) {
            onProgressSnapshot?.invoke(exoPlayer.currentPosition, exoPlayer.duration)
        }
    }

    override fun onCleared() {
        exoPlayer.release()
        super.onCleared()
    }

    private fun formatTime(ms: Long): String {
        if (ms <= 0) return "0:00"
        val total = ms / 1000
        return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
    }
}
