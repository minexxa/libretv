package com.libretv.tv

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.libretv.tv.core.Libretv
import com.libretv.tv.data.model.*
import com.libretv.tv.data.repo.Repository
import com.libretv.tv.player.PlayerViewModel
import com.libretv.tv.ui.PlayerScreen
import com.libretv.tv.ui.screen.*
import com.libretv.tv.ui.theme.MyTVTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private enum class Page { HOME, SEARCH, DETAIL, LIVE, SOURCES, HISTORY, PLAYER }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 初始化 Rust 引擎（JNI 直调，无 HTTP）
        val ok = Libretv.init(filesDir.absolutePath)
        Log.i("LibreTV", "引擎初始化: $ok")

        setContent {
            MyTVTheme {
                AppRoot(engineReady = ok)
            }
        }
    }

    @Composable
    private fun AppRoot(engineReady: Boolean) {
        val player: PlayerViewModel = viewModel()
        val scope = rememberCoroutineScope()
        var page by remember { mutableStateOf(Page.HOME) }
        var prevPage by remember { mutableStateOf(Page.HOME) }
        var sources by remember { mutableStateOf<List<SourceConfig>>(emptyList()) }
        var liveSources by remember { mutableStateOf<List<SourceConfig>>(emptyList()) }
        var recommendSource by remember { mutableStateOf("douban") }
        var searchQuery by remember { mutableStateOf("") }
        var detailItem by remember { mutableStateOf<Pair<String, SourceConfig>?>(null) }

        // 启动加载配置（默认源 / 直播源 / 偏好）
        LaunchedEffect(engineReady) {
            if (!engineReady) return@LaunchedEffect
            try {
                val st = Repository.status()
                val (savedVod, savedLive) = Repository.loadSources()
                sources = savedVod.ifEmpty { st.defaultSources }
                liveSources = savedLive.ifEmpty { st.defaultLiveSources }
                st.defaultRecommendSource?.let { recommendSource = it }
            } catch (e: Exception) {
                Log.e("LibreTV", "加载配置失败", e)
            }
        }

        // 停用的源不参与任何业务（搜索/直播/推荐/详情），源管理页仍展示全量
        val activeSources by derivedStateOf { sources.filter { it.enabled } }
        val activeLiveSources by derivedStateOf { liveSources.filter { it.enabled } }

        fun navigateTo(target: Page) {
            if (target != Page.PLAYER) prevPage = target
            page = target
        }

        fun playStream(
            url: String,
            title: String,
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
            prevPage = page
            player.play(
                url, title, referer, isLive, episodes, episodeIndex, baseTitle,
                sourceKey, vodId, sourceUrl, sourceDetail, resumePositionMs,
            )
            page = Page.PLAYER
        }

        fun recordHistory(
            item: HistoryItem,
        ) {
            scope.launch { Repository.saveHistory(item) }
        }

        // 当前播放对应的历史项快照：切集/进度变更时基于它更新并落盘
        var nowPlaying by remember { mutableStateOf<HistoryItem?>(null) }

        // 播放页切集时同步刷新历史，续播位置定位到新集
        DisposableEffect(player) {
            player.onEpisodeChanged = { index, url, epTitle ->
                nowPlaying?.let { base ->
                    val updated = base.copy(
                        title = epTitle.substringBefore(" · 第"),
                        episodeUrl = url,
                        episodeIndex = index,
                        episodeName = "第${index + 1}集",
                        position = 0L,
                        duration = 0L,
                        updatedAt = System.currentTimeMillis(),
                    )
                    nowPlaying = updated
                    recordHistory(updated)
                }
            }
            player.onProgressSnapshot = { pos, dur ->
                nowPlaying?.let { base ->
                    val updated = base.copy(position = pos, duration = dur, updatedAt = System.currentTimeMillis())
                    nowPlaying = updated
                    recordHistory(updated)
                }
            }
            onDispose {
                player.onEpisodeChanged = null
                player.onProgressSnapshot = null
            }
        }

        BackHandler(enabled = page != Page.HOME) {
            page = when (page) {
                Page.PLAYER -> prevPage
                else -> Page.HOME
            }
        }
        BackHandler(enabled = page == Page.HOME) { finish() }

        if (!engineReady) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Text("引擎初始化失败，请检查 so 是否正确打包", color = Color.Red, fontSize = 18.sp)
            }
            return
        }

        when (page) {
            Page.HOME -> HomeScreen(
                recommendSource = recommendSource,
                onOpenItem = { rec ->
                    // 推荐条目 → 搜索其标题拿 vodId，再用第一个源取详情
                    searchQuery = rec.title
                    navigateTo(Page.SEARCH)
                },
                onNavigate = { idx ->
                    navigateTo(
                        when (idx) {
                            1 -> Page.SEARCH
                            2 -> Page.LIVE
                            3 -> Page.SOURCES
                            4 -> Page.HISTORY
                            else -> Page.HOME
                        },
                    )
                },
            )

            Page.SEARCH -> SearchScreen(
                sources = activeSources,
                initialQuery = searchQuery,
                onOpenItem = { item ->
                    val src = activeSources.firstOrNull { it.key == item.sourceKey } ?: activeSources.firstOrNull()
                    if (src != null) {
                        detailItem = item.vodId to src
                        navigateTo(Page.DETAIL)
                    }
                },
                onBack = { page = Page.HOME },
            )

            Page.DETAIL -> detailItem?.let { (id, src) ->
                DetailScreen(
                    vodId = id,
                    source = src,
                    allSources = activeSources,
                    onPlay = { url, title, episodeIndex, detail, sourceCfg ->
                        playStream(
                            url = url,
                            title = title,
                            isLive = false,
                            episodes = detail.episodes,
                            episodeIndex = episodeIndex,
                            baseTitle = detail.title,
                            sourceKey = sourceCfg.key,
                            vodId = id,
                            sourceUrl = sourceCfg.url,
                            sourceDetail = sourceCfg.detail ?: "",
                        )
                        val h = HistoryItem(
                            key = "${src.key}:$id",
                            title = detail.title,
                            sourceKey = src.key,
                            cover = detail.cover,
                            vodId = id,
                            episodeUrl = url,
                            episodeIndex = episodeIndex,
                            episodeName = "第${episodeIndex + 1}集",
                            updatedAt = System.currentTimeMillis(),
                        )
                        nowPlaying = h
                        recordHistory(h)
                    },
                    onBack = { page = Page.SEARCH },
                )
            } ?: run { page = Page.HOME }

            Page.LIVE -> LiveScreen(
                liveSources = activeLiveSources,
                onPlay = { ch -> playStream(ch.url, ch.name, isLive = true) },
                onBack = { page = Page.HOME },
            )

            Page.SOURCES -> SourceScreen(
                sources = sources,
                liveSources = liveSources,
                onSourcesChanged = { v, l -> sources = v; liveSources = l },
                onBack = { page = Page.HOME },
            )

            Page.HISTORY -> HistoryScreen(
                onPlay = { h ->
                    val src = sources.firstOrNull { it.key == h.sourceKey } ?: sources.firstOrNull()
                    if (h.episodeUrl.isNullOrBlank() || src == null) {
                        if (src != null) {
                            detailItem = (h.vodId ?: "") to src
                            navigateTo(Page.DETAIL)
                        }
                    } else {
                        // 有直链：异步补详情拿完整剧集，带上进度续播
                        scope.launch {
                            val detail = h.vodId?.let { vid -> Repository.detail(vid, src) }
                            val eps = detail?.episodes ?: emptyList()
                            val idx = if (eps.isEmpty()) 0 else h.episodeIndex.coerceIn(eps.indices)
                            playStream(
                                url = h.episodeUrl,
                                title = h.episodeName?.let { "${h.title} · $it" } ?: h.title,
                                isLive = false,
                                episodes = eps,
                                episodeIndex = idx,
                                baseTitle = h.title,
                                sourceKey = src.key,
                                vodId = h.vodId ?: "",
                                sourceUrl = src.url,
                                sourceDetail = src.detail ?: "",
                                resumePositionMs = h.position,
                            )
                            nowPlaying = h
                        }
                    }
                },
                onBack = { page = Page.HOME },
            )

            Page.PLAYER -> PlayerScreen(viewModel = player, onBack = { page = prevPage })
        }
    }
}
