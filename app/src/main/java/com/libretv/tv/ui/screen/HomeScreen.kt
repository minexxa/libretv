package com.libretv.tv.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.tv.data.model.RecommendItem
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch

/** 顶部导航项，索引即 MainActivity.onNavigate 的映射：0=首页 1=搜索 2=直播 3=源管理 4=历史 */
private val NAV_ITEMS = listOf("首页", "搜索", "直播", "源管理", "历史")

/** 热榜分类（对齐原版：5 个豆瓣周榜 + 百度热播剧） */
private data class HotTab(val id: String, val label: String)
private val HOT_TABS = listOf(
    HotTab("douban_movie_weekly", "电影周榜"),
    HotTab("douban_tv_chinese", "国产剧周榜"),
    HotTab("douban_tv_global", "海外剧周榜"),
    HotTab("douban_show_chinese", "国内综艺"),
    HotTab("douban_show_global", "海外综艺"),
    HotTab("baidu_teleplay", "百度热播剧"),
)
private const val GRID_COLUMNS = 4

/**
 * 首页：顶部导航（Logo + Tab）+ 热榜分类 chips + 多行网格卡片。
 * 遥控器：
 *   导航条 左/右 切 Tab，OK 进入，下 到热榜 chips
 *   热榜区 左/右 切榜单，下 到卡片区
 *   卡片区 左/右/上/下 网格导航，OK 详情，上 回到热榜 chips
 */
@Composable
fun HomeScreen(
    recommendSource: String = "douban",
    onOpenItem: (RecommendItem) -> Unit,
    onNavigate: (Int) -> Unit,
) {
    var movieList by remember { mutableStateOf<List<RecommendItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var hotIndex by remember { mutableIntStateOf(0) }
    var focusedIndex by remember { mutableIntStateOf(0) }
    var focusZone by remember { mutableIntStateOf(0) } // 0=顶部导航 1=热榜chips 2=卡片
    var navIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(hotIndex) {
        loading = true
        movieList = try {
            Repository.hotList(HOT_TABS[hotIndex].id)
        } catch (e: Exception) {
            emptyList()
        }
        focusedIndex = 0
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (focusZone) {
                    0 -> when (event.key) {
                        Key.DirectionRight -> { navIndex = (navIndex + 1) % NAV_ITEMS.size; true }
                        Key.DirectionLeft -> { navIndex = (navIndex - 1 + NAV_ITEMS.size) % NAV_ITEMS.size; true }
                        Key.DirectionDown -> { focusZone = 1; true }
                        Key.DirectionCenter, Key.Enter -> { onNavigate(navIndex); true }
                        else -> false
                    }
                    1 -> when (event.key) {
                        Key.DirectionRight -> { hotIndex = (hotIndex + 1) % HOT_TABS.size; true }
                        Key.DirectionLeft -> { hotIndex = (hotIndex - 1 + HOT_TABS.size) % HOT_TABS.size; true }
                        Key.DirectionUp -> { focusZone = 0; true }
                        Key.DirectionDown -> { if (movieList.isNotEmpty()) focusZone = 2; true }
                        Key.DirectionCenter, Key.Enter -> { if (movieList.isNotEmpty()) focusZone = 2; true }
                        else -> false
                    }
                    else -> when (event.key) {
                        Key.DirectionRight -> { focusedIndex = (focusedIndex + 1).coerceAtMost(movieList.size - 1); true }
                        Key.DirectionLeft -> { focusedIndex = (focusedIndex - 1).coerceAtLeast(0); true }
                        Key.DirectionDown -> { focusedIndex = (focusedIndex + GRID_COLUMNS).coerceAtMost(movieList.size - 1); true }
                        Key.DirectionUp -> {
                            if (focusedIndex < GRID_COLUMNS) focusZone = 1
                            else focusedIndex -= GRID_COLUMNS
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> { movieList.getOrNull(focusedIndex)?.let(onOpenItem); true }
                        else -> false
                    }
                }
            }
    ) {
        // ===== 顶部导航栏（参考原前端 header）=====
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF101012)).padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("LibreTV", color = Color(0xFF00E5D4), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text("·", color = Color(0xFF444444), fontSize = 18.sp)
            Spacer(Modifier.width(8.dp))
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                NAV_ITEMS.forEachIndexed { index, label ->
                    val navFocused = focusZone == 0 && index == navIndex
                    val isCurrent = index == 0
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .background(when {
                                navFocused -> Color(0xFF00E5D4)
                                isCurrent -> Color(0xFF1C3A38)
                                else -> Color.Transparent
                            })
                            .border(1.dp, if (navFocused) Color.White else Color(0xFF333333), RoundedCornerShape(8.dp))
                            .onFocusChanged { if (it.isFocused && focusZone == 0) navIndex = index }
                            .focusable().clickable { onNavigate(index) }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, color = if (navFocused) Color.Black else if (isCurrent) Color(0xFF00E5D4) else Color(0xFFAAAAAA), fontSize = 15.sp)
                    }
                    if (index < NAV_ITEMS.size - 1) Spacer(Modifier.width(6.dp))
                }
            }
        }

        // ===== 内容区 =====
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
            // 热榜 chips
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HOT_TABS.forEachIndexed { index, tab ->
                    val chipFocused = focusZone == 1 && index == hotIndex
                    val isActive = index == hotIndex
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(18.dp))
                            .background(if (isActive) Color(0xFF00E5D4) else Color(0xFF1C1C1E))
                            .border(1.dp, if (chipFocused) Color.White else Color(0xFF333333), RoundedCornerShape(18.dp))
                            .clickable { hotIndex = index }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    ) {
                        Text(tab.label, color = if (isActive) Color.Black else Color(0xFFAAAAAA), fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF00E5D4))
                }
                movieList.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("该榜单暂无数据，可左右切换其他榜单", color = Color.Gray, fontSize = 15.sp)
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(GRID_COLUMNS),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(movieList) { index, item ->
                        RecommendCard(
                            item = item,
                            focused = focusZone == 2 && index == focusedIndex,
                            onFocus = { if (focusZone == 2) focusedIndex = index },
                            onClick = { onOpenItem(item) },
                        )
                    }
                }
            }
        }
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
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (focused) Color(0xFF2A2A2E) else Color(0xFF141416))
            .border(
                width = if (focused) 3.dp else 1.dp,
                color = if (focused) Color(0xFF00E5D4) else Color(0xFF333333),
                shape = RoundedCornerShape(10.dp),
            )
            .onFocusChanged { if (it.isFocused) onFocus() }
            .focusable().clickable { onClick() }
            .padding(8.dp),
    ) {
        Box {
            AsyncImage(
                model = item.cover,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(6.dp)),
            )
            item.rating?.let { rating ->
                Box(
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .clip(RoundedCornerShape(12.dp)).background(Color(0xCCFFC107)).padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(rating, color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(item.title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start)
    }
}
