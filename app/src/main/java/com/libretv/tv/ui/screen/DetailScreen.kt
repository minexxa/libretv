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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.tv.data.model.SourceConfig
import com.libretv.tv.data.model.VideoDetail
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch

/**
 * 详情页：显示影片信息 + 选集网格 + 画质探测。
 * OK 播放选中集，返回回到搜索/首页。
 */
@Composable
fun DetailScreen(
    vodId: String,
    source: SourceConfig,
    allSources: List<SourceConfig>,
    onPlay: (url: String, title: String, episodeIndex: Int, detail: VideoDetail, source: SourceConfig) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<VideoDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedEpisode by remember { mutableIntStateOf(0) }
    val qualities = remember { mutableStateMapOf<Int, String>() }

    LaunchedEffect(vodId, source.key) {
        loading = true
        error = null
        try {
            detail = Repository.detail(vodId, source)
            if (detail == null) error = "未找到播放资源"
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    // 进入页面时对前几集做画质探测
    LaunchedEffect(detail) {
        detail?.let { d ->
            val probeItems = org.json.JSONArray().apply {
                d.episodes.take(8).forEachIndexed { i, url ->
                    put(org.json.JSONObject().put("url", url).put("label", "第${i + 1}集"))
                }
            }
            Repository.quality(probeItems) { result ->
                val label = result.optString("label")
                val h = result.optInt("height")
                val index = label.removePrefix("第").substringBefore("集").toIntOrNull()?.minus(1)
                if (index != null && h > 0) qualities[index] = "${h}P"
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.Back -> { onBack(); true }
                    Key.DirectionCenter, Key.Enter -> {
                        detail?.let { d ->
                            d.episodes.getOrNull(selectedEpisode)?.let { url ->
                                onPlay(url, "${d.title} · 第${selectedEpisode + 1}集", selectedEpisode, d, source)
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
    ) {
        when {
            loading -> CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Color(0xFF00E5D4),
            )
            error != null -> Text(
                error ?: "加载失败",
                color = Color.Red,
                fontSize = 18.sp,
                modifier = Modifier.align(Alignment.Center),
            )
            detail != null -> {
                val d = detail!!
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        AsyncImage(
                            model = d.cover,
                            contentDescription = d.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(180.dp, 240.dp)
                                .clip(RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.width(20.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.title, color = Color.White, fontSize = 26.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                listOfNotNull(d.year, d.typeName, d.area).joinToString(" · "),
                                color = Color(0xFFAAAAAA), fontSize = 14.sp,
                            )
                            d.director?.let { Text("导演: $it", color = Color(0xFF888888), fontSize = 13.sp) }
                            d.actor?.let { Text("主演: $it", color = Color(0xFF888888), fontSize = 13.sp, maxLines = 2) }
                            Spacer(Modifier.height(8.dp))
                            d.desc?.let {
                                Text(it, color = Color(0xFFBBBBBB), fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    Spacer(Modifier.height(20.dp))
                    Text("选集 (${d.episodes.size}) · 左右选择 · OK 播放", color = Color(0xFF00E5D4), fontSize = 16.sp)
                    Spacer(Modifier.height(12.dp))

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 96.dp),
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(d.episodes) { index, _ ->
                            val focused = index == selectedEpisode
                            Box(
                                modifier = Modifier
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (focused) Color(0xFF00E5D4) else Color(0xFF1C1C1E))
                                    .border(1.dp, if (focused) Color.White else Color(0xFF333333), RoundedCornerShape(6.dp))
                                    .onFocusChanged { if (it.isFocused) selectedEpisode = index }
                                    .focusable()
                                    .clickable {
                                        selectedEpisode = index
                                        onPlay(d.episodes[index], "${d.title} · 第${index + 1}集", index, d, source)
                                    }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val q = qualities[index]
                                Text(
                                    if (q != null) "${index + 1} · $q" else "${index + 1}",
                                    color = if (focused) Color.Black else Color.White,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
