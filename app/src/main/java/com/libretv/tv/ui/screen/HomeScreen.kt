package com.libretv.tv.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.tv.data.model.RecommendItem
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch

private val NAV_ITEMS = listOf("搜索", "直播", "源管理", "历史")

/**
 * 首页推荐：豆瓣/热榜横向卡片 + 底部导航条。
 * 遥控器：
 *   内容区 左/右 选片，OK 详情，下 进入导航条
 *   导航条 左/右 切 Tab，OK 进入，上 回内容区
 */
@Composable
fun HomeScreen(
    recommendSource: String = "douban",
    onOpenItem: (RecommendItem) -> Unit,
    onNavigate: (Int) -> Unit,
) {
    var movieList by remember { mutableStateOf<List<RecommendItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var focusedIndex by remember { mutableIntStateOf(0) }
    var focusZone by remember { mutableIntStateOf(0) } // 0=卡片 1=导航
    var navIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(recommendSource) {
        loading = true
        movieList = when (recommendSource) {
            "hot-list" -> Repository.hotList("douban-top250")
            else -> Repository.douban("movie", "热门", 0, 30)
        }
        focusedIndex = 0
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(24.dp)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when {
                    focusZone == 0 -> when (event.key) {
                        Key.DirectionRight -> { focusedIndex = (focusedIndex + 1).coerceAtMost(movieList.size - 1); true }
                        Key.DirectionLeft -> { focusedIndex = (focusedIndex - 1).coerceAtLeast(0); true }
                        Key.DirectionDown -> { focusZone = 1; true }
                        Key.DirectionCenter, Key.Enter -> { movieList.getOrNull(focusedIndex)?.let(onOpenItem); true }
                        else -> false
                    }
                    else -> when (event.key) {
                        Key.DirectionRight -> { navIndex = (navIndex + 1) % NAV_ITEMS.size; true }
                        Key.DirectionLeft -> { navIndex = (navIndex - 1 + NAV_ITEMS.size) % NAV_ITEMS.size; true }
                        Key.DirectionUp -> { focusZone = 0; true }
                        Key.DirectionCenter, Key.Enter -> { onNavigate(navIndex + 1); true }
                        else -> false
                    }
                }
            }
    ) {
        Text("LibreTV", color = Color(0xFF00E5D4), fontSize = 28.sp)
        Text("影视点播 · 直播 · 推荐", color = Color(0xFF777777), fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))

        if (loading) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        } else if (movieList.isEmpty()) {
            Text("暂无推荐内容，可到「源管理」检查配置或到「直播」观看", color = Color.Gray, fontSize = 16.sp)
        } else {
            Text("热门影视", color = Color.White, fontSize = 18.sp)
            Spacer(Modifier.height(12.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(end = 48.dp),
            ) {
                items(movieList.size) { index ->
                    RecommendCard(
                        item = movieList[index],
                        focused = focusZone == 0 && index == focusedIndex,
                        onFocus = { if (focusZone == 0) focusedIndex = index },
                        onClick = { onOpenItem(movieList[index]) },
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // 底部导航条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF141416))
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NAV_ITEMS.forEachIndexed { index, label ->
                val focused = focusZone == 1 && index == navIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (focused) Color(0xFF00E5D4) else Color.Transparent)
                        .border(1.dp, if (focused) Color.White else Color(0xFF333333), RoundedCornerShape(6.dp))
                        .onFocusChanged { if (it.isFocused && focusZone == 1) navIndex = index }
                        .focusable()
                        .clickable { onNavigate(index + 1) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = if (focused) Color.Black else Color(0xFFAAAAAA), fontSize = 15.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (focusZone == 0) "左/右选片 · OK 详情 · 下 进入导航" else "左/右切栏目 · OK 进入 · 上 返回影片",
            color = Color(0xFF555555), fontSize = 12.sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RecommendCard(
    item: RecommendItem,
    focused: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(180.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) Color(0xFF2A2A2E) else Color(0xFF141416))
            .border(
                width = if (focused) 3.dp else 1.dp,
                color = if (focused) Color(0xFF00E5D4) else Color(0xFF333333),
                shape = RoundedCornerShape(8.dp),
            )
            .onFocusChanged { if (it.isFocused) onFocus() }
            .focusable()
            .clickable { onClick() }
            .padding(8.dp),
    ) {
        AsyncImage(
            model = item.cover,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(RoundedCornerShape(6.dp)),
        )
        Spacer(Modifier.height(8.dp))
        Text(item.title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        item.rating?.let { Text("评分 $it", color = Color(0xFFFFC107), fontSize = 12.sp) }
    }
}
