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
        ) {
            prevPage = page
            player.play(url, title, referer, isLive, episodes, episodeIndex, baseTitle)
            page = Page.PLAYER
        }

        fun recordHistory(
            item: HistoryItem,
        ) {
            scope.launch { Repository.saveHistory(item) }
        }

        // 播放页切集时同步刷新历史，续播位置定位到新集
        DisposableEffect(player) {
            player.onEpisodeChanged = { index, url, epTitle ->
                detailItem?.let { (id, src) ->
                    recordHistory(
                        HistoryItem(
                            key = "${src.key}:$id",
                            title = epTitle.substringBefore(" · 第"),
                            sourceKey = src.key,
                            vodId = id,
                            episodeUrl = url,
                            episodeIndex = index,
                            episodeName = "第${index + 1}集",
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            onDispose { player.onEpisodeChanged = null }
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
                sources = sources,
                initialQuery = searchQuery,
                onOpenItem = { item ->
                    val src = sources.firstOrNull { it.key == item.sourceKey } ?: sources.firstOrNull()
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
                    allSources = sources,
                    onPlay = { url, title, episodeIndex, detail, _ ->
                        playStream(
                            url = url,
                            title = title,
                            isLive = false,
                            episodes = detail.episodes,
                            episodeIndex = episodeIndex,
                            baseTitle = detail.title,
                        )
                        recordHistory(
                            HistoryItem(
                                key = "${src.key}:$id",
                                title = detail.title,
                                sourceKey = src.key,
                                cover = detail.cover,
                                vodId = id,
                                episodeUrl = url,
                                episodeIndex = episodeIndex,
                                episodeName = "第${episodeIndex + 1}集",
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    },
                    onBack = { page = Page.SEARCH },
                )
            } ?: run { page = Page.HOME }

            Page.LIVE -> LiveScreen(
                liveSources = liveSources,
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
                    if (!h.episodeUrl.isNullOrBlank()) {
                        playStream(h.episodeUrl, h.title, isLive = false)
                    } else {
                        detailItem = (h.vodId ?: "") to (sources.firstOrNull { it.key == h.sourceKey } ?: sources.firstOrNull()!!)
                        navigateTo(Page.DETAIL)
                    }
                },
                onBack = { page = Page.HOME },
            )

            Page.PLAYER -> PlayerScreen(viewModel = player, onBack = { page = prevPage })
        }
    }
}
