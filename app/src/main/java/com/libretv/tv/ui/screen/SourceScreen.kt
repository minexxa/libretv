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
import com.libretv.tv.data.model.SourceConfig
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch

/**
 * 源管理页：查看/测试点播源与直播源，支持从订阅链接导入。
 * 配置持久化在 Rust SQLite 的 settings 分区。
 */
@Composable
fun SourceScreen(
    sources: List<SourceConfig>,
    liveSources: List<SourceConfig>,
    onSourcesChanged: (List<SourceConfig>, List<SourceConfig>) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var vodSources by remember(sources) { mutableStateOf(sources) }
    var iptvSources by remember(liveSources) { mutableStateOf(liveSources) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var importUrl by remember { mutableStateOf("") }

    val currentList = if (showImport) emptyList<SourceConfig>() else vodSources + iptvSources

    fun persist() {
        scope.launch {
            val settings = org.json.JSONObject()
            settings.put("sources", org.json.JSONArray(vodSources.map { it.toJson() }))
            settings.put("liveSources", org.json.JSONArray(iptvSources.map { it.toJson() }))
            Repository.saveSettings(settings)
            onSourcesChanged(vodSources, iptvSources)
        }
    }

    fun testSelected() {
        val all = vodSources + iptvSources
        val target = all.getOrNull(selectedIndex) ?: return
        testing = true
        status = "正在测试 ${target.name}…"
        scope.launch {
            try {
                val r = Repository.testSource(target.url)
                status = r.fold(
                    onSuccess = { "✓ ${target.name} 可用（$it 条）" },
                    onFailure = { "✗ ${target.name}: ${it.message}" },
                )
            } finally {
                testing = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(24.dp)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> { selectedIndex = (selectedIndex + 1).coerceAtMost(currentList.size - 1); true }
                    Key.DirectionUp -> { selectedIndex = (selectedIndex - 1).coerceAtLeast(0); true }
                    Key.DirectionCenter, Key.Enter -> { testSelected(); true }
                    Key.Back -> { onBack(); true }
                    else -> false
                }
            }
    ) {
        Text("源管理", color = Color.White, fontSize = 24.sp)
        Spacer(Modifier.height(6.dp))
        Text("上下选择 · OK 测活 · 返回退出", color = Color(0xFF666666), fontSize = 12.sp)
        Spacer(Modifier.height(16.dp))

        Text("点播源 (${vodSources.size})", color = Color(0xFF00E5D4), fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))

        val all = vodSources + iptvSources
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(all) { index, src ->
                val focused = index == selectedIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (focused) Color(0xFF2A2A2E) else Color(0xFF141416))
                        .border(2.dp, if (focused) Color(0xFF00E5D4) else Color.Transparent, RoundedCornerShape(5.dp))
                        .onFocusChanged { if (it.isFocused) selectedIndex = index }
                        .focusable()
                        .clickable { testSelected() }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(src.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(src.url, color = Color(0xFF777777), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        if (testing) CircularProgressIndicator(color = Color(0xFF00E5D4), modifier = Modifier.size(24.dp))
        Text(status, color = Color(0xFFAAAAAA), fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        Text("提示：编辑源请在 rust/ 同目录的配置文件中设置 DEFAULT_SOURCES / DEFAULT_LIVE_SOURCES 环境变量", color = Color(0xFF555555), fontSize = 11.sp)
    }
}
