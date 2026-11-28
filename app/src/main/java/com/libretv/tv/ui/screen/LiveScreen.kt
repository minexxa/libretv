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
import com.libretv.tv.data.model.LiveChannel
import com.libretv.tv.data.model.SourceConfig
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch

/**
 * 直播页：左侧频道列表（分组），右侧 EPG 节目单。
 * 左右键在频道/EPG 间切换，OK 播放选中频道。
 */
@Composable
fun LiveScreen(
    liveSources: List<SourceConfig>,
    onPlay: (LiveChannel) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var channels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var groups by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedGroup by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var epg by remember { mutableStateOf<List<com.libretv.tv.data.model.EpgProgram>>(emptyList()) }
    var focusPane by remember { mutableIntStateOf(0) } // 0=频道 1=EPG

    val filtered = remember(channels, selectedGroup) {
        if (selectedGroup.isEmpty()) channels else channels.filter { it.group == selectedGroup }
    }

    fun loadPlaylist(url: String) {
        loading = true
        scope.launch {
            try {
                val list = Repository.livePlaylist(url)
                channels = list
                groups = list.map { it.group }.filter { it.isNotEmpty() }.distinct().sorted()
                selectedGroup = groups.firstOrNull() ?: ""
                selectedIndex = 0
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(liveSources.firstOrNull()?.url) {
        liveSources.firstOrNull()?.url?.let { loadPlaylist(it) }
    }

    // 选中频道变化时加载 EPG
    LaunchedEffect(filtered.getOrNull(selectedIndex)?.tvgId) {
        val ch = filtered.getOrNull(selectedIndex)
        val epgUrl = ch?.epgUrl ?: liveSources.firstOrNull()?.epg
        val tvgId = ch?.tvgId
        if (epgUrl != null && tvgId != null) {
            epg = Repository.liveEpg(epgUrl, tvgId)
        } else {
            epg = emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(20.dp)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> {
                        if (focusPane == 0) selectedIndex = (selectedIndex - 1).coerceAtLeast(0); true
                    }
                    Key.DirectionDown -> {
                        if (focusPane == 0) selectedIndex = (selectedIndex + 1).coerceAtMost(filtered.size - 1); true
                    }
                    Key.DirectionLeft -> {
                        if (groups.isNotEmpty()) {
                            val i = groups.indexOf(selectedGroup)
                            selectedGroup = groups[(i - 1 + groups.size) % groups.size]
                            selectedIndex = 0
                        }
                        true
                    }
                    Key.DirectionRight -> {
                        if (groups.isNotEmpty()) {
                            val i = groups.indexOf(selectedGroup)
                            selectedGroup = groups[(i + 1) % groups.size]
                            selectedIndex = 0
                        }
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        filtered.getOrNull(selectedIndex)?.let { onPlay(it) }; true
                    }
                    Key.Back -> { onBack(); true }
                    else -> false
                }
            }
    ) {
        Text("直播 · ${selectedGroup.ifEmpty { "全部" }}", color = Color.White, fontSize = 24.sp)
        Spacer(Modifier.height(6.dp))
        Text("左右切换分组 · 上下选频道 · OK 播放 · 返回退出", color = Color(0xFF666666), fontSize = 12.sp)
        Spacer(Modifier.height(16.dp))

        if (loading) {
            CircularProgressIndicator(color = Color(0xFF00E5D4))
        } else if (filtered.isEmpty()) {
            Text("暂无频道，请检查直播源配置", color = Color.Gray, fontSize = 16.sp)
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(filtered) { index, ch ->
                        LiveChannelRow(ch, focused = index == selectedIndex, onFocus = { selectedIndex = index })
                    }
                }
                Spacer(Modifier.width(16.dp))
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("节目单", color = Color(0xFF00E5D4), fontSize = 16.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (epg.isEmpty()) {
                        item { Text("暂无节目单", color = Color(0xFF777777), fontSize = 13.sp) }
                    } else {
                        itemsIndexed(epg) { _, p ->
                            Column {
                                Text("${p.start}  ${p.title}", color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                p.description?.let { Text(it, color = Color(0xFF777777), fontSize = 11.sp, maxLines = 1) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveChannelRow(ch: LiveChannel, focused: Boolean, onFocus: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(if (focused) Color(0xFF00E5D4) else Color(0xFF141416))
            .border(1.dp, if (focused) Color.White else Color(0xFF222222), RoundedCornerShape(4.dp))
            .onFocusChanged { if (it.isFocused) onFocus() }
            .focusable()
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            ch.name,
            color = if (focused) Color.Black else Color.White,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
