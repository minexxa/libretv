package com.libretv.tv.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.tv.data.model.SourceConfig
import com.libretv.tv.data.repo.Repository
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val TABS = listOf("点播源", "直播源", "订阅导入")

/**
 * 源管理页（对齐原版）：点播源 / 直播源 / 订阅导入 三个 Tab。
 * - 点播源、直播源：逐个添加、编辑、删除、启用/停用、测活；持久化到 Rust SQLite settings。
 * - 订阅导入：解析订阅链接，批量去重导入。
 */
@Composable
fun SourceScreen(
    sources: List<SourceConfig>,
    liveSources: List<SourceConfig>,
    onSourcesChanged: (List<SourceConfig>, List<SourceConfig>) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var vodSources by remember(sources) { mutableStateOf(sources) }
    var iptvSources by remember(liveSources) { mutableStateOf(liveSources) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }

    // 当前 Tab 的列表与操作
    val currentList = if (tab == 0) vodSources else iptvSources
    val isLiveTab = tab == 1

    // 测活延迟缓存：url -> "123ms" / "失败"
    var latency by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var testing by remember { mutableStateOf(false) }

    // 操作菜单：选中源后的动作面板
    var actionOpen by remember { mutableStateOf(false) }
    var actionIndex by remember { mutableIntStateOf(0) }
    // 编辑/添加表单：null=关闭，"add" 新增，否则为编辑目标的 key
    var editTarget by remember { mutableStateOf<String?>(null) } // null=关闭, "add"=新增, 其它=源key
    var formName by remember { mutableStateOf("") }
    var formUrl by remember { mutableStateOf("") }
    var formDetail by remember { mutableStateOf("") }
    var formEpg by remember { mutableStateOf("") }
    val nameFocus = remember { FocusRequester() }

    // 订阅导入
    var importOpen by remember { mutableStateOf(false) }
    var importUrl by remember { mutableStateOf("") }
    var importBusy by remember { mutableStateOf(false) }
    var pendingVod by remember { mutableStateOf<List<SourceConfig>>(emptyList()) }
    var pendingLive by remember { mutableStateOf<List<SourceConfig>>(emptyList()) }
    val urlFocus = remember { FocusRequester() }

    val overlayOpen = actionOpen || editTarget != null || importOpen
    val rowCount = currentList.size + 1 // 末尾是「添加」

    fun persist(v: List<SourceConfig>, l: List<SourceConfig>) {
        scope.launch {
            val settings = JSONObject().apply {
                put("sources", JSONArray(v.map { it.toJson() }))
                put("liveSources", JSONArray(l.map { it.toJson() }))
            }
            Repository.saveSettings(settings)
            onSourcesChanged(v, l)
        }
    }

    fun replaceCurrent(newList: List<SourceConfig>) {
        if (isLiveTab) {
            iptvSources = newList; persist(vodSources, newList)
        } else {
            vodSources = newList; persist(newList, iptvSources)
        }
    }

    fun testOne(src: SourceConfig) {
        testing = true
        status = "正在测试 ${src.name}…"
        scope.launch {
            try {
                val r = Repository.testSource(src.url)
                val label = r.fold(
                    onSuccess = { "${it}ms" },
                    onFailure = { "失败" },
                )
                latency = latency + (src.url to label)
                status = r.fold(
                    onSuccess = { "✓ ${src.name} 可用（$it 条）" },
                    onFailure = { "✗ ${src.name}: ${it.message}" },
                )
            } finally {
                testing = false
            }
        }
    }

    fun testAll() {
        if (testing || currentList.isEmpty()) return
        testing = true
        status = "正在批量测活 ${currentList.size} 个源…"
        scope.launch {
            val result = mutableMapOf<String, String>()
            currentList.forEach { s ->
                val r = Repository.testSource(s.url)
                result[s.url] = r.fold(onSuccess = { "${it}ms" }, onFailure = { "失败" })
            }
            latency = latency + result
            val okCount = result.values.count { it != "失败" }
            status = "测活完成：$okCount/${currentList.size} 可用"
            testing = false
        }
    }

    fun openAdd() {
        formName = ""; formUrl = ""; formDetail = ""; formEpg = ""
        editTarget = "add"
    }

    fun openEdit(src: SourceConfig) {
        formName = src.name; formUrl = src.url
        formDetail = src.detail ?: ""; formEpg = src.epg ?: ""
        editTarget = src.key
    }

    fun saveForm() {
        val name = formName.trim()
        val url = formUrl.trim().trimEnd('/')
        if (name.isEmpty() || !url.startsWith("http://") && !url.startsWith("https://")) {
            status = "名称不能为空，URL 需以 http(s):// 开头"
            return
        }
        val newList = currentList.toMutableList()
        if (editTarget == "add") {
            val key = "${if (isLiveTab) "live" else "vod"}_${System.currentTimeMillis()}"
            newList.add(
                SourceConfig(
                    key = key, name = name, url = url,
                    detail = formDetail.trim().ifBlank { null },
                    epg = if (isLiveTab) formEpg.trim().ifBlank { null } else null,
                ),
            )
            status = "已添加：$name"
        } else {
            val idx = newList.indexOfFirst { it.key == editTarget }
            if (idx >= 0) {
                newList[idx] = newList[idx].copy(
                    name = name, url = url,
                    detail = formDetail.trim().ifBlank { null },
                    epg = if (isLiveTab) formEpg.trim().ifBlank { null } else newList[idx].epg,
                )
                status = "已保存：$name"
            }
        }
        replaceCurrent(newList)
        editTarget = null
    }

    fun deleteSelectedSource() {
        val target = currentList.getOrNull(selectedIndex) ?: return
        val newList = currentList.toMutableList().also { it.remove(target) }
        replaceCurrent(newList)
        selectedIndex = selectedIndex.coerceAtMost(newList.size)
        actionOpen = false
        status = "已删除：${target.name}"
    }

    fun toggleSelectedEnabled() {
        val target = currentList.getOrNull(selectedIndex) ?: return
        val newList = currentList.toMutableList()
        val idx = newList.indexOfFirst { it.key == target.key }
        if (idx >= 0) newList[idx] = newList[idx].copy(enabled = !target.enabled)
        replaceCurrent(newList)
        actionOpen = false
        status = "${target.name} 已${if (target.enabled) "停用" else "启用"}"
    }

    // 订阅解析
    fun parseSources(arr: JSONArray?): List<SourceConfig> =
        (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val o = arr?.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url").trim().trimEnd('/')
            if (!url.startsWith("http")) return@mapNotNull null
            SourceConfig(
                key = o.optString("key").ifBlank { "imp_${System.currentTimeMillis()}_$i" },
                name = o.optString("name").ifBlank { url },
                url = url,
                detail = o.optString("detail").takeIf { it.isNotBlank() },
                epg = o.optString("epg").takeIf { it.isNotBlank() },
                isAdult = o.optBoolean("isAdult"),
            )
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
                    pendingVod = parseSources(r.optJSONArray("sources"))
                    pendingLive = parseSources(r.optJSONArray("liveSources"))
                    status = "解析到 ${pendingVod.size} 个点播源 / ${pendingLive.size} 个直播源，按确认导入"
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
        val addVod = pendingVod.filterNot { it.url in existing }.mapIndexed { i, s -> s.copy(key = "imp_v${ts}_$i") }
        val addLive = pendingLive.filterNot { it.url in existing }.mapIndexed { i, s -> s.copy(key = "imp_l${ts}_$i") }
        val skipped = (pendingVod.size + pendingLive.size) - (addVod.size + addLive.size)
        val newVod = vodSources + addVod
        val newLive = iptvSources + addLive
        vodSources = newVod; iptvSources = newLive; selectedIndex = 0
        persist(newVod, newLive)
        pendingVod = emptyList(); pendingLive = emptyList()
        importOpen = false; importUrl = ""
        status = "已导入 ${addVod.size} 个点播源 / ${addLive.size} 个直播源" +
            (if (skipped > 0) "（跳过 $skipped 个重复）" else "")
    }

    LaunchedEffect(editTarget) {
        if (editTarget != null) try { nameFocus.requestFocus() } catch (_: Exception) { }
    }
    LaunchedEffect(importOpen) {
        if (importOpen) try { urlFocus.requestFocus() } catch (_: Exception) { }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when {
                        // 编辑/添加表单
                        editTarget != null -> when (event.key) {
                            Key.Back -> { editTarget = null; true }
                            else -> false // 交给 TextField 输入
                        }
                        // 操作菜单
                        actionOpen -> when (event.key) {
                            Key.DirectionUp -> { actionIndex = (actionIndex - 1 + 4) % 4; true }
                            Key.DirectionDown -> { actionIndex = (actionIndex + 1) % 4; true }
                            Key.DirectionCenter, Key.Enter -> {
                                when (actionIndex) {
                                    0 -> currentList.getOrNull(selectedIndex)?.let { testOne(it) }
                                    1 -> currentList.getOrNull(selectedIndex)?.let { openEdit(it) }
                                    2 -> toggleSelectedEnabled()
                                    3 -> deleteSelectedSource()
                                }
                                true
                            }
                            Key.Back -> { actionOpen = false; true }
                            else -> false
                        }
                        // 订阅面板
                        importOpen -> when (event.key) {
                            Key.Back -> {
                                importOpen = false; pendingVod = emptyList(); pendingLive = emptyList()
                                true
                            }
                            else -> false
                        }
                        // 列表主界面
                        else -> when (event.key) {
                            Key.DirectionLeft -> { tab = (tab - 1 + TABS.size) % TABS.size; selectedIndex = 0; true }
                            Key.DirectionRight -> { tab = (tab + 1) % TABS.size; selectedIndex = 0; true }
                            Key.DirectionUp -> { if (tab != 2) selectedIndex = (selectedIndex - 1).coerceAtLeast(0); true }
                            Key.DirectionDown -> {
                                if (tab != 2) selectedIndex = (selectedIndex + 1).coerceAtMost(rowCount - 1)
                                true
                            }
                            Key.DirectionCenter, Key.Enter -> {
                                if (tab == 2) {
                                    importOpen = true
                                } else if (selectedIndex >= currentList.size) {
                                    openAdd()
                                } else {
                                    actionIndex = 0; actionOpen = true
                                }
                                true
                            }
                            Key.Back -> { onBack(); true }
                            else -> false
                        }
                    }
                }
        ) {
            Text("源管理", color = Color.White, fontSize = 24.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "左右切 Tab · 上下选源 · OK 操作 · 返回退出",
                color = Color(0xFF666666), fontSize = 12.sp,
            )
            Spacer(Modifier.height(12.dp))

            // Tab 行
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TABS.forEachIndexed { i, label ->
                    val focused = tab == i
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (focused) Color(0xFF00E5D4) else Color(0xFF1C1C1E))
                            .border(1.dp, if (focused) Color.White else Color(0xFF333333), RoundedCornerShape(8.dp))
                            .clickable { tab = i; selectedIndex = 0 }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(label, color = if (focused) Color.Black else Color(0xFFAAAAAA), fontSize = 15.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            when (tab) {
                0, 1 -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${TABS[tab]} ${currentList.size}",
                            color = Color(0xFF00E5D4), fontSize = 16.sp, modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { testAll() }, enabled = !testing) {
                            Text(if (testing) "测活中…" else "批量测活")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(currentList) { index, src ->
                            SourceRow(
                                src = src,
                                focused = index == selectedIndex,
                                latency = latency[src.url],
                                onFocus = { selectedIndex = index },
                                onClick = { selectedIndex = index; actionIndex = 0; actionOpen = true },
                            )
                        }
                        item {
                            val focused = selectedIndex == currentList.size
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (focused) Color(0xFF1E3A38) else Color(0xFF141416))
                                    .border(2.dp, if (focused) Color(0xFF00E5D4) else Color.Transparent, RoundedCornerShape(6.dp))
                                    .onFocusChanged { if (it.isFocused) selectedIndex = currentList.size }
                                    .focusable()
                                    .clickable { openAdd() }
                                    .padding(14.dp),
                            ) {
                                Text(
                                    if (isLiveTab) "＋ 添加直播源…" else "＋ 添加点播 API…",
                                    color = if (focused) Color(0xFF00E5D4) else Color(0xFF888888), fontSize = 14.sp,
                                )
                            }
                        }
                    }
                }
                2 -> {
                    Column(Modifier.weight(1f)) {
                        Text("数据源订阅导入", color = Color.White, fontSize = 18.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "填入订阅链接，解析后可一次导入多个点播源 / 直播源。\n支持 LibreTV / TVBox / 接口目录 JSON。",
                            color = Color(0xFF888888), fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(onClick = { importOpen = true }) { Text("打开订阅导入面板") }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "已保存：点播 ${vodSources.size} · 直播 ${iptvSources.size}",
                            color = Color(0xFFAAAAAA), fontSize = 13.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            if (testing) CircularProgressIndicator(color = Color(0xFF00E5D4), modifier = Modifier.size(22.dp))
            Text(status, color = Color(0xFFAAAAAA), fontSize = 13.sp)
        }

        // ===== 源操作菜单 =====
        if (actionOpen) {
            val target = currentList.getOrNull(selectedIndex)
            ActionMenu(
                sourceName = target?.name ?: "",
                enabled = target?.enabled ?: true,
                selected = actionIndex,
                onSelect = { idx ->
                    when (idx) {
                        0 -> target?.let { testOne(it) }
                        1 -> target?.let { openEdit(it) }
                        2 -> toggleSelectedEnabled()
                        3 -> deleteSelectedSource()
                    }
                },
                onDismiss = { actionOpen = false },
            )
        }

        // ===== 添加/编辑表单 =====
        if (editTarget != null) {
            SourceFormDialog(
                isEdit = editTarget != "add",
                isLive = isLiveTab,
                name = formName, url = formUrl, detail = formDetail, epg = formEpg,
                onNameChange = { formName = it }, onUrlChange = { formUrl = it },
                onDetailChange = { formDetail = it }, onEpgChange = { formEpg = it },
                nameFocus = nameFocus,
                onSave = { saveForm() },
                onDismiss = { editTarget = null },
            )
        }

        // ===== 订阅导入面板 =====
        if (importOpen) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0xEE000000)).padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1C1C20)).border(2.dp, Color(0xFF00E5D4), RoundedCornerShape(12.dp))
                        .padding(24.dp),
                ) {
                    Text("导入订阅", color = Color(0xFF00E5D4), fontSize = 22.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("遥控器移动光标，长按 OK 可粘贴；也可连接鼠标/手机输入法输入", color = Color(0xFF666666), fontSize = 12.sp)
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(
                        value = importUrl, onValueChange = { importUrl = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(urlFocus),
                        singleLine = true, label = { Text("https://example.com/subscribe.json") },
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
                            importOpen = false; pendingVod = emptyList(); pendingLive = emptyList()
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
private fun SourceRow(
    src: SourceConfig,
    focused: Boolean,
    latency: String?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
            .background(if (focused) Color(0xFF2A2A2E) else Color(0xFF141416))
            .border(2.dp, if (focused) Color(0xFF00E5D4) else Color.Transparent, RoundedCornerShape(6.dp))
            .onFocusChanged { if (it.isFocused) onFocus() }
            .focusable().clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (src.enabled) "✓" else "✗",
            color = if (src.enabled) Color(0xFF00E5D4) else Color(0xFF666666), fontSize = 16.sp,
            modifier = Modifier.padding(end = 10.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(src.name + if (!src.enabled) "（已停用）" else "",
                color = if (src.enabled) Color.White else Color(0xFF888888), fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(src.url, color = Color(0xFF777777), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (latency != null) {
            Spacer(Modifier.width(8.dp))
            Text(latency, color = if (latency == "失败") Color(0xFFFF6B6B) else Color(0xFF4CAF50), fontSize = 12.sp)
        }
    }
}

@Composable
private fun ActionMenu(
    sourceName: String,
    enabled: Boolean,
    selected: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val actions = listOf("测活", "编辑", if (enabled) "停用" else "启用", "删除")
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0x99000000)).padding(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.width(320.dp).clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF1C1C20)).border(2.dp, Color(0xFF00E5D4), RoundedCornerShape(12.dp))
                .padding(20.dp),
        ) {
            Text(sourceName, color = Color.White, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Text("上下选择 · OK 执行 · 返回关闭", color = Color(0xFF666666), fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
            actions.forEachIndexed { i, label ->
                val focused = i == selected
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .background(if (focused) Color(0xFF00E5D4) else Color(0xFF2A2A2E))
                        .pointerInput(i) { detectTapGestures { onSelect(i) } }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(label, color = if (focused) Color.Black else if (i == 3) Color(0xFFFF6B6B) else Color.White, fontSize = 15.sp)
                }
                if (i < actions.size - 1) Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun SourceFormDialog(
    isEdit: Boolean,
    isLive: Boolean,
    name: String, url: String, detail: String, epg: String,
    onNameChange: (String) -> Unit, onUrlChange: (String) -> Unit,
    onDetailChange: (String) -> Unit, onEpgChange: (String) -> Unit,
    nameFocus: FocusRequester,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0x99000000)).padding(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(0.8f).clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF1C1C20)).border(2.dp, Color(0xFF00E5D4), RoundedCornerShape(12.dp))
                .padding(24.dp),
        ) {
            Text(if (isEdit) "编辑${if (isLive) "直播源" else "点播源"}" else "添加${if (isLive) "直播源" else "点播 API"}",
                color = Color(0xFF00E5D4), fontSize = 20.sp)
            Spacer(Modifier.height(6.dp))
            Text("可连接鼠标或手机输入法输入，OK/保存生效，返回取消", color = Color(0xFF666666), fontSize = 12.sp)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(value = name, onValueChange = onNameChange,
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocus),
                singleLine = true, label = { Text("名称") })
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(value = url, onValueChange = onUrlChange,
                modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("接口地址 (https://…)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave() }))
            if (!isLive) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = detail, onValueChange = onDetailChange,
                    modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("详情页地址（可选）") })
            } else {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = epg, onValueChange = onEpgChange,
                    modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("EPG 地址（可选）") })
            }
            Spacer(Modifier.height(16.dp))
            Row {
                Button(onClick = onSave) { Text("保存") }
                Spacer(Modifier.width(12.dp))
                Button(onClick = onDismiss) { Text("取消") }
            }
        }
    }
}
