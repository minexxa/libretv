package com.libretv.tv.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.tv.data.model.HistoryItem
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch

/**
 * 历史页：显示 Rust SQLite 中的观看记录，OK 续播，删除键移除。
 */
@Composable
fun HistoryScreen(
    onPlay: (HistoryItem) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<HistoryItem>>(emptyList()) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }

    fun load() {
        scope.launch {
            items = Repository.loadHistory()
            status = if (items.isEmpty()) "暂无观看记录" else ""
        }
    }

    LaunchedEffect(Unit) { load() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(24.dp)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> { selectedIndex = (selectedIndex + 1).coerceAtMost(items.size - 1); true }
                    Key.DirectionUp -> { selectedIndex = (selectedIndex - 1).coerceAtLeast(0); true }
                    Key.DirectionCenter, Key.Enter -> {
                        items.getOrNull(selectedIndex)?.let { onPlay(it) }; true
                    }
                    Key.Delete, Key.Backspace -> {
                        items.getOrNull(selectedIndex)?.let { item ->
                            scope.launch { Repository.deleteHistory(item.key); load() }
                        }
                        true
                    }
                    Key.Back -> { onBack(); true }
                    else -> false
                }
            }
    ) {
        Text("观看历史", color = Color.White, fontSize = 24.sp)
        Spacer(Modifier.height(6.dp))
        Text("上下选择 · OK 续播 · 删除键移除 · 返回退出", color = Color(0xFF666666), fontSize = 12.sp)
        Spacer(Modifier.height(16.dp))

        if (items.isEmpty()) {
            Text(status, color = Color.Gray, fontSize = 16.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(items) { index, item ->
                    val focused = index == selectedIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (focused) Color(0xFF2A2A2E) else Color(0xFF141416))
                            .border(2.dp, if (focused) Color(0xFF00E5D4) else Color.Transparent, RoundedCornerShape(6.dp))
                            .onFocusChanged { if (it.isFocused) selectedIndex = index }
                            .focusable()
                            .clickable { onPlay(item) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                            val progress = if (item.duration > 0) " · ${item.position * 100 / item.duration}%" else ""
                            Text(
                                "${item.sourceKey}$progress${item.episodeName?.let { " · $it" } ?: ""}",
                                color = Color(0xFF888888), fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
