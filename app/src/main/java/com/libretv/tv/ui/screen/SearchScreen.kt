package com.libretv.tv.ui.screen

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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.tv.core.Libretv
import com.libretv.tv.data.model.SourceConfig
import com.libretv.tv.data.model.VideoItem
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 搜索页：从当前数据源配置发起聚合搜索，NDJSON 逐源回调状态。
 * 简化输入：TV 遥控器无法方便地输入中文，采用「热门关键词快捷标签 + 上屏键盘（系统输入法）」。
 */
@Composable
fun SearchScreen(
    sources: List<SourceConfig>,
    initialQuery: String = "",
    onOpenItem: (VideoItem) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var sourceStatus by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var focusedIndex by remember { mutableIntStateOf(0) }

    val hotKeywords = listOf("recent", "热门", "电影", "电视剧", "综艺", "动漫")

    fun doSearch(wd: String) {
        if (wd.isBlank() || sources.isEmpty()) return
        query = wd
        loading = true
        results = emptyList()
        sourceStatus = "正在搜索…"
        scope.launch {
            try {
                results = Repository.search(
                    wd = wd,
                    sources = sources,
                    onSource = { event ->
                        val name = event.optString("sourceName")
                        val ok = event.optBoolean("ok")
                        sourceStatus = "$name ${if (ok) "完成" else "失败"}"
                    },
                )
                sourceStatus = "共 ${results.size} 条结果"
            } catch (e: Exception) {
                sourceStatus = "搜索失败: ${e.message}"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) doSearch(initialQuery)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(24.dp)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> {
                        focusedIndex = (focusedIndex + 1).coerceAtMost(results.size - 1); true
                    }
                    Key.DirectionUp -> {
                        focusedIndex = (focusedIndex - 1).coerceAtLeast(0); true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        results.getOrNull(focusedIndex)?.let { onOpenItem(it) }; true
                    }
                    Key.Back -> { onBack(); true }
                    else -> false
                }
            }
    ) {
        Text("搜索", color = Color.White, fontSize = 24.sp)
        Spacer(Modifier.height(12.dp))
        Text("关键词: $query", color = Color(0xFFAAAAAA), fontSize = 15.sp)
        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            hotKeywords.forEach { kw ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF1C1C1E))
                        .clickable { doSearch(kw) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) { Text(kw, color = Color(0xFF00E5D4), fontSize = 13.sp) }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(sourceStatus, color = Color(0xFF888888), fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))

        if (loading && results.isEmpty()) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(results) { index, item ->
                    SearchResultRow(
                        item = item,
                        focused = index == focusedIndex,
                        onFocus = { focusedIndex = index },
                        onClick = { onOpenItem(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    item: VideoItem,
    focused: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (focused) Color(0xFF2A2A2E) else Color(0xFF141416))
            .border(
                if (focused) 2.dp else 0.dp,
                if (focused) Color(0xFF00E5D4) else Color.Transparent,
                RoundedCornerShape(6.dp),
            )
            .onFocusChanged { if (it.isFocused) onFocus() }
            .focusable()
            .clickable { onClick() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = item.pic,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(72.dp, 96.dp)
                .clip(RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.name, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                listOfNotNull(item.year, item.typeName, item.remarks).joinToString(" · "),
                color = Color(0xFF888888),
                fontSize = 12.sp,
                maxLines = 1,
            )
            Text(item.sourceName, color = Color(0xFF00E5D4), fontSize = 11.sp)
        }
    }
}
