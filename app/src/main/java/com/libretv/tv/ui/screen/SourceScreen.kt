package com.libretv.tv.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.tv.data.model.SourceConfig
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * 源管理页：查看/测活/删除点播源与直播源，并支持从订阅链接导入。
 * 配置持久化在 Rust SQLite 的 settings 分区，重启后仍然生效。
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

    // 导入面板状态
    var importOpen by remember { mutableStateOf(false) }
    var importUrl by remember { mutableStateOf("") }
    var importBusy by remember { mutableStateOf(false) }
    var pendingVod by remember { mutableStateOf<List<SourceConfig>>(emptyList()) }
    var pendingLive by remember { mutableStateOf<List<SourceConfig>>(emptyList()) }
    val urlFocus = remember { FocusRequester() }

    val all = vodSources + iptvSources

    fun persist(v: List<SourceConfig>, l: List<SourceConfig>) {
        scope.launch {
            val settings = org.json.JSONObject()
            settings.put("sources", JSONArray(v.map { it.toJson() }))
            settings.put("liveSources", JSONArray(l.map { it.toJson() }))
            Repository.saveSettings(settings)
            onSourcesChanged(v, l)
        }
    }

    fun testSelected() {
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

    fun deleteSelected() {
        val target = all.getOrNull(selectedIndex) ?: return
        val v = vodSources.toMutableList()
        val l = iptvSources.toMutableList()
        if (!v.remove(target)) l.remove(target)
        vodSources = v
        iptvSources = l
        selectedIndex = selectedIndex.coerceAtMost((v.size + l.size - 1).coerceAtLeast(0))
        status = "已删除：${target.name}"
        persist(v, l)
    }

    fun parseSources(arr: JSONArray?): List<SourceConfig> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url").trim().trimEnd('/')
            if (!url.startsWith("http")) return@mapNotNull null
            val name = o.optString("name").ifBlank { url }
            SourceConfig(
                key = o.optString("key").ifBlank { "imp_${System.currentTimeMillis()}_${i}" },
                name = name,
                url = url,
                detail = o.optString("detail").takeIf { it.isNotBlank() },
                epg = o.optString("epg").takeIf { it.isNotBlank() },
                isAdult = o.optBoolean("isAdult"),
            )
        }
    }

    fun doImport() {
        val url = importUrl.trim().trimEnd('/')
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            status = "请输入以 http(s):// 开头的订阅地址"
            return
        }
        importBusy = true
        status = "正在解析订阅…"
        scope.launch {
            try {
                val r = Repository.fetchSourceList(url)
                if (r == null) {
                    status = "解析失败：引擎无响应"
                } else {
                    val vs = parseSources(r.optJSONArray("sources"))
                    val ls = parseSources(r.optJSONArray("liveSources"))
                    pendingVod = vs
                    pendingLive = ls
                    status = "解析到 ${vs.size} 个点播源 / ${ls.size} 个直播源，按 OK 确认导入"
                }
            } catch (e: Exception) {
                status = "解析失败：${e.message}"
            } finally {
                importBusy = false
            }
        }
    }

    fun confirmImport() {
        if (pendingVod.isEmpty() && pendingLive.isEmpty()) return
        val ts = System.currentTimeMillis()
        val existing = (vodSources.map { it.url.trimEnd('/') } + iptvSources.map { it.url.trimEnd('/') }).toSet()
        val addVod = pendingVod.filterNot { it.url in existing }
            .mapIndexed { i, s -> s.copy(key = "imp_v${ts}_$i") }
        val addLive = pendingLive.filterNot { it.url in existing }
            .mapIndexed { i, s -> s.copy(key = "imp_l${ts}_$i") }
        val skipped = (pendingVod.size + pendingLive.size) - (addVod.size + addLive.size)
        val newVod = vodSources + addVod
        val newLive = iptvSources + addLive
        vodSources = newVod
        iptvSources = newLive
        selectedIndex = 0
        persist(newVod, newLive)
        pendingVod = emptyList()
        pendingLive = emptyList()
        importOpen = false
        importUrl = ""
        status = "已导入 ${addVod.size} 个点播源 / ${addLive.size} 个直播源" +
            (if (skipped > 0) "（跳过 $skipped 个重复）" else "")
    }

    LaunchedEffect(importOpen) {
        if (importOpen) urlFocus.requestFocus()
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    if (importOpen) {
                        // 导入面板：仅拦截返回键，其余交给输入框（保证可正常输入）
                        when (event.key) {
                            Key.Back -> {
                                importOpen = false
                                pendingVod = emptyList()
                                pendingLive = emptyList()
                                status = ""
                                true
                            }
                            Key.Enter, Key.DirectionCenter -> {
                                if (pendingVod.isNotEmpty() || pendingLive.isNotEmpty()) confirmImport() else doImport()
                                true
                            }
                            else -> false
                        }
                    } else {
                        when (event.key) {
                            Key.DirectionDown -> {
                                selectedIndex = (selectedIndex + 1).coerceAtMost(all.size)
                                true
                            }
                            Key.DirectionUp -> {
                                selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                                true
                            }
                            Key.DirectionCenter, Key.Enter -> {
                                if (selectedIndex >= all.size) {
                                    importOpen = true
                                } else {
                                    testSelected()
                                }
                                true
                            }
                            Key.DirectionLeft -> {
                                if (selectedIndex < all.size) deleteSelected()
                                true
                            }
                            Key.Back -> { onBack(); true }
                            else -> false
                        }
                    }
                }
        ) {
            Text("源管理", color = Color.White, fontSize = 24.sp)
            Spacer(Modifier.height(6.dp))
            Text("上下选择 · OK 测活 · 左键删除 · 返回退出", color = Color(0xFF666666), fontSize = 12.sp)
            Spacer(Modifier.height(16.dp))

            Text(
                "点播源 ${vodSources.size} · 直播源 ${iptvSources.size}",
                color = Color(0xFF00E5D4), fontSize = 16.sp,
            )
            Spacer(Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(all) { index, src ->
                    SourceRow(
                        src = src,
                        focused = index == selectedIndex,
                        onClick = { testSelected() },
                        onFocus = { selectedIndex = index },
                    )
                }
                item {
                    val focused = selectedIndex == all.size
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (focused) Color(0xFF1E3A38) else Color(0xFF141416))
                            .border(2.dp, if (focused) Color(0xFF00E5D4) else Color.Transparent, RoundedCornerShape(5.dp))
                            .onFocusChanged { if (it.isFocused) selectedIndex = all.size }
                            .focusable()
                            .clickable { importOpen = true }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "＋ 导入订阅链接…",
                            color = if (focused) Color(0xFF00E5D4) else Color(0xFF888888),
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            if (testing) CircularProgressIndicator(color = Color(0xFF00E5D4), modifier = Modifier.size(24.dp))
            Text(status, color = Color(0xFFAAAAAA), fontSize = 13.sp)
        }

        // 导入面板（覆盖层）
        if (importOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xEE000000))
                    .padding(32.dp)
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.Back -> {
                                importOpen = false
                                pendingVod = emptyList()
                                pendingLive = emptyList()
                                status = ""
                                true
                            }
                            Key.Enter, Key.DirectionCenter -> {
                                if (pendingVod.isNotEmpty() || pendingLive.isNotEmpty()) confirmImport() else doImport()
                                true
                            }
                            else -> false
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1C1C20))
                        .border(2.dp, Color(0xFF00E5D4), RoundedCornerShape(12.dp))
                        .padding(24.dp),
                ) {
                    Text("导入订阅", color = Color(0xFF00E5D4), fontSize = 22.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("支持 LibreTV / TVBox / 接口目录 JSON 订阅链接", color = Color(0xFF888888), fontSize = 12.sp)
                    Text("遥控器方向键移动光标，长按 OK 可粘贴；或连接鼠标/使用手机输入法输入", color = Color(0xFF666666), fontSize = 12.sp)
                    Spacer(Modifier.height(16.dp))

                    OutlinedTextField(
                        value = importUrl,
                        onValueChange = { importUrl = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(urlFocus),
                        singleLine = true,
                        label = { Text("https://example.com/subscribe.json") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (!importBusy) doImport() }),
                    )

                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { if (!importBusy) doImport() }, enabled = !importBusy) {
                            Text(if (importBusy) "解析中…" else "解析订阅")
                        }
                        Spacer(Modifier.width(12.dp))
                        if (pendingVod.isNotEmpty() || pendingLive.isNotEmpty()) {
                            Button(onClick = { confirmImport() }) { Text("确认导入") }
                        }
                        Spacer(Modifier.width(12.dp))
                        Button(onClick = {
                            importOpen = false
                            pendingVod = emptyList()
                            pendingLive = emptyList()
                        }) { Text("取消") }
                    }

                    Spacer(Modifier.height(12.dp))
                    if (importBusy) CircularProgressIndicator(color = Color(0xFF00E5D4), modifier = Modifier.size(24.dp))
                    Text(status, color = Color(0xFFAAAAAA), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun SourceRow(src: SourceConfig, focused: Boolean, onClick: () -> Unit, onFocus: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(if (focused) Color(0xFF2A2A2E) else Color(0xFF141416))
            .border(2.dp, if (focused) Color(0xFF00E5D4) else Color.Transparent, RoundedCornerShape(5.dp))
            .onFocusChanged { if (it.isFocused) onFocus() }
            .focusable()
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(src.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(src.url, color = Color(0xFF777777), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
