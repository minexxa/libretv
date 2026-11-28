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

/** 播放器界面：OK 暂停/切换控制条，左右快进快退，返回退出。 */
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val controls by viewModel.controlsVisible.collectAsState()
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        while (true) {
            viewModel.updateProgress()
            delay(1000)
        }
    }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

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
                        viewModel.togglePlayPause(); viewModel.toggleControls(); true
                    }
                    Key.DirectionLeft -> { viewModel.seekBy(-10_000); true }
                    Key.DirectionRight -> { viewModel.seekBy(10_000); true }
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
                    .background(Color(0xAA000000))
                    .padding(20.dp),
            ) {
                Text((state as? PlaybackState.Ready)?.title ?: "", color = Color.White, fontSize = 22.sp)
                Spacer(Modifier.height(6.dp))
                val p by viewModel.progress.collectAsState()
                Text("${formatTime(p.position)} / ${formatTime(p.duration)}", color = Color.Gray, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Text("OK 暂停/播放 · 左右快进快退 · 返回退出", color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}
