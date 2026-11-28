package com.libretv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.libretv.tv.player.PlaybackState
import com.libretv.tv.player.PlayerViewModel
import kotlinx.coroutines.delay

/**
 * 播放器界面：
 *   OK           暂停/播放并显示控制条
 *   左/右         快退/快进 10 秒
 *   上/下         上一集/下一集
 *   菜单键(M)/右长 打开/收起右侧剧集侧栏（侧栏内上下选集、OK 切集）
 *   返回          退出
 * 顶部显示续播提示，控制条含画质角标，5 秒无操作自动隐藏。
 */
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val controls by viewModel.controlsVisible.collectAsState()
    val episode by viewModel.episodeInfo.collectAsState()
    val episodeUrls by viewModel.episodeUrls.collectAsState()
    val qualityLabel by viewModel.qualityLabel.collectAsState()
    val resumeHint by viewModel.resumeHint.collectAsState()

    val focusRequester = remember { FocusRequester() }
    var sidePanelOpen by remember { mutableStateOf(false) }
    var panelIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            viewModel.updateProgress()
            delay(1000)
        }
    }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    // 控制条显示 5 秒后自动收起
    LaunchedEffect(controls) {
        if (controls) {
            delay(5000)
            viewModel.hideControls()
        }
    }
    // 续播提示 4 秒后自动消失
    LaunchedEffect(resumeHint) {
        if (resumeHint.isNotEmpty()) {
            delay(4000)
            viewModel.clearResumeHint()
        }
    }

    // 进入侧栏时把焦点定位到当前集
    LaunchedEffect(sidePanelOpen) {
        if (sidePanelOpen) panelIndex = episode.index
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                // 菜单键（KEYCODE_MENU=82）切换剧集侧栏，多集时有效
                if (event.key == Key(82) && episodeUrls.size > 1) {
                    sidePanelOpen = !sidePanelOpen
                    return@onKeyEvent true
                }
                // 侧栏打开时，方向键在侧栏内选集
                if (sidePanelOpen && episodeUrls.size > 1) {
                    when (event.key) {
                        Key.DirectionUp -> { panelIndex = (panelIndex - 1).coerceAtLeast(0); true }
                        Key.DirectionDown -> { panelIndex = (panelIndex + 1).coerceAtMost(episodeUrls.size - 1); true }
                        Key.DirectionCenter, Key.Enter -> { viewModel.playEpisode(panelIndex); true }
                        Key.DirectionLeft, Key.Back -> { sidePanelOpen = false; true }
                        else -> false
                    }
                } else {
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter -> {
                            viewModel.togglePlayPause(); viewModel.showControls(); true
                        }
                        Key.DirectionLeft -> { viewModel.seekBy(-10_000); viewModel.showControls(); true }
                        Key.DirectionRight -> { viewModel.seekBy(10_000); viewModel.showControls(); true }
                        Key.DirectionUp -> {
                            if (episode.total > 1) { viewModel.prevEpisode(); true } else false
                        }
                        Key.DirectionDown -> {
                            if (episode.total > 1) { viewModel.nextEpisode(); true } else false
                        }
                        Key.Back -> { viewModel.flushProgress(); onBack(); true }
                        else -> false
                    }
                }
            }
    ) {
        // ===== 主体：播放区 + 可选剧集侧栏 =====
        Row(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = viewModel.exoPlayer
                            useController = false
                            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (sidePanelOpen && episodeUrls.size > 1) {
                EpisodeSidePanel(
                    urls = episodeUrls,
                    currentIndex = episode.index,
                    panelIndex = panelIndex,
                    qualityLabel = qualityLabel,
                    onSelect = { idx -> panelIndex = idx; viewModel.playEpisode(idx) },
                    onClose = { sidePanelOpen = false },
                    modifier = Modifier.width(300.dp).fillMaxHeight(),
                )
            }
        }

        // 缓冲 / 错误提示
        when (val s = state) {
            is PlaybackState.Loading -> CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.primary,
            )
            is PlaybackState.Error -> Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("播放失败", color = Color.White, fontSize = 20.sp)
                Spacer(Modifier.height(8.dp))
                Text(s.message, color = Color.Gray, fontSize = 14.sp, textAlign = TextAlign.Center)
            }
            else -> Unit
        }

        // 续播提示条（顶部）
        if (resumeHint.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xDD1C3A38))
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            ) {
                Text(resumeHint, color = Color(0xFF00E5D4), fontSize = 14.sp)
            }
        }

        // 控制条（底部）
        if (controls) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(if (sidePanelOpen && episodeUrls.size > 1) 0.7f else 1f)
                    .background(Color(0xCC000000))
                    .padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        episode.title.ifEmpty { (state as? PlaybackState.Ready)?.title ?: "" },
                        color = Color.White, fontSize = 22.sp,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (qualityLabel.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        QualityBadge(qualityLabel)
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (episode.total > 1) {
                    Text("第 ${episode.index + 1} / ${episode.total} 集", color = Color(0xFF00E5D4), fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                }
                val p by viewModel.progress.collectAsState()
                ProgressBar(position = p.position, duration = p.duration)
                Spacer(Modifier.height(6.dp))
                Text("${formatTime(p.position)} / ${formatTime(p.duration)}", color = Color.Gray, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                val hint = if (episode.total > 1) {
                    "OK 暂停/播放 · 左右快进快退 · 上下切集 · 侧栏选集(菜单键) · 返回退出"
                } else {
                    "OK 暂停/播放 · 左右快进快退 · 返回退出"
                }
                Text(hint, color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}

/** 画质角标 */
@Composable
private fun QualityBadge(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF00E5D4))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(label, color = Color.Black, fontSize = 12.sp)
    }
}

/** 右侧剧集侧栏 */
@Composable
private fun EpisodeSidePanel(
    urls: List<String>,
    currentIndex: Int,
    panelIndex: Int,
    qualityLabel: String,
    onSelect: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(Color(0xEE101014))
            .border(1.dp, Color(0xFF2A2A2E)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("剧集 (${urls.size})", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f))
            if (qualityLabel.isNotEmpty()) QualityBadge(qualityLabel)
        }
        Text("上下选集 · OK 播放 · 左键收起", color = Color(0xFF666666), fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(urls) { index, _ ->
                val isCurrent = index == currentIndex
                val isFocused = index == panelIndex
                val bg = when {
                    isFocused -> Color(0xFF00E5D4)
                    isCurrent -> Color(0xFF1C3A38)
                    else -> Color(0xFF1C1C1E)
                }
                val fg = if (isFocused) Color.Black else if (isCurrent) Color(0xFF00E5D4) else Color.White
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(bg)
                        .border(
                            if (isCurrent) 1.dp else 0.dp,
                            if (isCurrent) Color(0xFF00E5D4) else Color.Transparent,
                            RoundedCornerShape(6.dp),
                        )
                        .clickable { onSelect(index) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        if (isCurrent) "第${index + 1}集 · 正在播放" else "第${index + 1}集",
                        color = fg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 可视化进度条：底层灰底 + 上层青色进度。 */
@Composable
private fun ProgressBar(position: Long, duration: Long) {
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(Color(0x44FFFFFF)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(6.dp)
                .background(Color(0xFF00E5D4)),
        )
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}
