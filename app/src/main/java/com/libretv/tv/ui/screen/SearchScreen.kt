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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.tv.data.model.SourceConfig
import com.libretv.tv.data.model.VideoItem
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch

/** 上屏键盘布局：26 字母 + 10 数字 + 功能键 */
private val KEY_ROWS: List<List<String>> = listOf(
    "ABCDEFGHIJKLM".map { it.toString() },
    "NOPQRSTUVWXYZ".map { it.toString() },
    "0123456789".map { it.toString() },
    listOf("空格", "删除", "搜索"),
)

/**
 * 搜索页：聚合搜索 + TV 上屏键盘（26 字母/数字）。
 * 遥控器：
 *   热门词/键盘/结果三区，上下切换；方向键在区内移动，OK 确认。
 *   键盘 OK 输入字符，「搜索」键发起搜索；中文可用热门词快捷标签。
 */
@Composable
fun SearchScreen(
    sources: List<SourceConfig>,
    initialQuery: String = "",
    onOpenItem: (VideoItem) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val rootFocus = remember { FocusRequester() }
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var sourceStatus by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    val hotKeywords = listOf("recent", "热门", "电影", "电视剧", "综艺", "动漫")

    var zone by remember { mutableIntStateOf(1) } // 0=热门词 1=键盘 2=结果
    var hotIndex by remember { mutableIntStateOf(0) }
    var keyRow by remember { mutableIntStateOf(0) }
    var keyCol by remember { mutableIntStateOf(0) }
    var focusedIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) { rootFocus.requestFocus() }

    fun doSearch(wd: String) {
        val q = wd.trim()
        if (q.isEmpty() || sources.isEmpty()) {
            sourceStatus = if (sources.isEmpty()) "请先在「源管理」导入点播源" else "请输入关键词"
            return
        }
        query = q
        loading = true
        results = emptyList()
        sourceStatus = "正在搜索…"
        scope.launch {
            try {
                results = Repository.search(
                    wd = q,
                    sources = sources,
                    onSource = { event ->
                        val name = event.optString("sourceName")
                        val ok = event.optBoolean("ok")
                        sourceStatus = "$name ${if (ok) "完成" else "失败"}"
                    },
                )
                sourceStatus = "共 ${results.size} 条结果"
                if (results.isNotEmpty()) {
                    focusedIndex = 0
                    zone = 2
                }
            } catch (e: Exception) {
                sourceStatus = "搜索失败: ${e.message}"
            } finally {
                loading = false
            }
        }
    }

    fun pressKey(label: String) {
        when (label) {
            "空格" -> query += " "
            "删除" -> query = query.dropLast(1)
            "搜索" -> doSearch(query)
            else -> query += label
        }
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) doSearch(initialQuery)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (zone) {
                    0 -> when (event.key) { // 热门词
                        Key.DirectionRight -> { hotIndex = (hotIndex + 1) % hotKeywords.size; true }
                        Key.DirectionLeft -> { hotIndex = (hotIndex - 1 + hotKeywords.size) % hotKeywords.size; true }
                        Key.DirectionDown -> { zone = 1; keyRow = 0; keyCol = 0; true }
                        Key.DirectionCenter, Key.Enter -> { doSearch(hotKeywords[hotIndex]); true }
                        Key.Back -> { onBack(); true }
                        else -> false
                    }
                    1 -> when (event.key) { // 键盘
                        Key.DirectionLeft -> { keyCol = (keyCol - 1).coerceAtLeast(0); true }
                        Key.DirectionRight -> { keyCol = (keyCol + 1).coerceAtMost(KEY_ROWS[keyRow].size - 1); true }
                        Key.DirectionUp -> {
                            if (keyRow == 0) { zone = 0 }
                            else { keyRow--; keyCol = keyCol.coerceAtMost(KEY_ROWS[keyRow].size - 1) }
                            true
                        }
                        Key.DirectionDown -> {
                            if (keyRow == KEY_ROWS.size - 1) {
                                if (results.isNotEmpty()) zone = 2
                            } else { keyRow++; keyCol = keyCol.coerceAtMost(KEY_ROWS[keyRow].size - 1) }
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> { pressKey(KEY_ROWS[keyRow][keyCol]); true }
                        Key.Back -> { onBack(); true }
                        else -> false
                    }
                    else -> when (event.key) { // 结果
                        Key.DirectionUp -> {
                            if (focusedIndex == 0) { zone = 1 }
                            else focusedIndex--
                            true
                        }
                        Key.DirectionDown -> { focusedIndex = (focusedIndex + 1).coerceAtMost(results.size - 1); true }
                        Key.DirectionCenter, Key.Enter -> { results.getOrNull(focusedIndex)?.let(onOpenItem); true }
                        Key.Back -> { zone = 1; true }
                        else -> false
                    }
                }
            }
    ) {
        Text("搜索", color = Color.White, fontSize = 22.sp)
        Spacer(Modifier.height(10.dp))

        // 输入框（只读回显）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1C1C1E))
                .border(1.dp, Color(0xFF00E5D4), RoundedCornerShape(6.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                if (query.isEmpty()) "用下方键盘输入关键词…" else query,
                color = if (query.isEmpty()) Color(0xFF666666) else Color.White,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))

        // 热门词快捷标签（中文入口）
        Text("热门：", color = Color(0xFF666666), fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            hotKeywords.forEachIndexed { index, kw ->
                val hotFocused = zone == 0 && index == hotIndex
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (hotFocused) Color(0xFF00E5D4) else Color(0xFF1C1C1E))
                        .clickable { doSearch(kw) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) { Text(kw, color = if (hotFocused) Color.Black else Color(0xFF00E5D4), fontSize = 13.sp) }
            }
        }
        Spacer(Modifier.height(10.dp))

        Text(sourceStatus, color = Color(0xFF888888), fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))

        // 结果列表
        Box(modifier = Modifier.weight(1f)) {
            if (loading && results.isEmpty()) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            } else if (results.isEmpty()) {
                Text("暂无结果。输入关键词后按「搜索」，或点热门词。", color = Color(0xFF666666), fontSize = 13.sp)
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(results) { index, item ->
                        SearchResultRow(
                            item = item,
                            focused = zone == 2 && index == focusedIndex,
                            onClick = { onOpenItem(item) },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 上屏键盘
        Text("键盘（方向键移动 · OK 输入）：", color = Color(0xFF666666), fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            KEY_ROWS.forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEachIndexed { c, label ->
                        val keyFocused = zone == 1 && r == keyRow && c == keyCol
                        val isAction = label == "搜索" || label == "删除" || label == "空格"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    when {
                                        keyFocused -> Color(0xFF00E5D4)
                                        isAction -> Color(0xFF1C3A38)
                                        else -> Color(0xFF1C1C1E)
                                    }
                                )
                                .border(1.dp, if (keyFocused) Color.White else Color(0xFF333333), RoundedCornerShape(5.dp))
                                .clickable { pressKey(label) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                color = if (keyFocused) Color.Black else if (isAction) Color(0xFF00E5D4) else Color.White,
                                fontSize = if (isAction) 13.sp else 15.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    item: VideoItem,
    focused: Boolean,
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
            .clickable(onClick = onClick)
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
