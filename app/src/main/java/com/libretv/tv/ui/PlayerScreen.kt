package com.libretv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.libretv.tv.player.PlaybackState
import com.libretv.tv.player.PlayerViewModel
import kotlinx.coroutines.delay

/**
 * 播放器界面：
 *   OK      暂停/播放并显示控制条
 *   左/右    快退/快进 10 秒
 *   上/下    上一集/下一集（点播多集时）
 *   返回     退出
 * 控制条 5 秒无操作自动隐藏；缓冲/错误有独立提示。
 */
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val controls by viewModel.controlsVisible.collectAsState()
    val episode by viewModel.episodeInfo.collectAsState()
    val focusRequester = remember { FocusRequester() }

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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        viewModel.togglePlayPause()
                        viewModel.showControls()
                        true
                    }
                    Key.DirectionLeft -> { viewModel.seekBy(-10_000); viewModel.showControls(); true }
                    Key.DirectionRight -> { viewModel.seekBy(10_000); viewModel.showControls(); true }
                    Key.DirectionUp -> {
                        if (episode.total > 1) { viewModel.prevEpisode(); true } else false
                    }
                    Key.DirectionDown -> {
                        if (episode.total > 1) { viewModel.nextEpisode(); true } else false
                    }
                    Key.Back -> { onBack(); true }
                    else -> false
                }
            }
    ) {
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

        if (controls) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Color(0xCC000000))
                    .padding(20.dp),
            ) {
                Text(episode.title.ifEmpty { (state as? PlaybackState.Ready)?.title ?: "" }, color = Color.White, fontSize = 22.sp)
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
                    "OK 暂停/播放 · 左右快进快退 · 上下切集 · 返回退出"
                } else {
                    "OK 暂停/播放 · 左右快进快退 · 返回退出"
                }
                Text(hint, color = Color.Gray, fontSize = 12.sp)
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
