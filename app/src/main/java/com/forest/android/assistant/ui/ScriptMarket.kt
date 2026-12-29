package com.forest.android.assistant.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.forest.android.assistant.BuildConfig
import com.forest.android.assistant.R
import com.forest.android.assistant.core.market.MARKET_REPO
import com.forest.android.assistant.core.market.MarketDataSource
import com.forest.android.assistant.core.market.MarketRelease
import com.forest.android.assistant.core.market.MarketRepository
import com.forest.android.assistant.core.market.MarketSource
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AppToast as Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 导入任务与进度跟随页面宿主，旋转设备不会中断文件导入或丢失结果。 */
internal class MarketImportSession : ViewModel() {
    val importing = mutableStateOf(false)
    val installed = mutableStateOf<Map<MarketSource, String>?>(null)
    val batchMode = mutableStateOf(false)
    val plan = mutableStateOf<List<MarketBatchItem>?>(null)
    val progress = mutableStateOf<MarketBatchProgress?>(null)
    val results = mutableStateOf<List<MarketBatchResult>?>(null)
}

@Composable
internal fun ScriptMarket(
    taskNames: List<String>,
    onBack: () -> Unit,
    onImported: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onUpdate: () -> Unit = {}
) {
    ScriptMarketContent(
        taskNames = taskNames,
        onImported = onImported,
        onOpenTask = onOpenTask,
        onUpdate = onUpdate,
        embedded = false,
        onBack = onBack
    )
}

@Composable
internal fun ScriptMarketContent(
    taskNames: List<String>,
    onImported: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onUpdate: () -> Unit = {},
    embedded: Boolean = false,
    onBack: () -> Unit = {}
) {
    val context = LocalContext.current
    val repository = remember(context) { MarketRepository(context.applicationContext) }
    val owner = requireNotNull(androidx.activity.compose.LocalActivity.current) as androidx.lifecycle.ViewModelStoreOwner
    val session = remember(owner) { ViewModelProvider(owner)[MarketImportSession::class.java] }
    val scope = session.viewModelScope
    var catalog by remember { mutableStateOf<List<MarketRelease>?>(null) }
    var marketSources by remember { mutableStateOf<List<MarketDataSource>>(emptyList()) }
    var refresh by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var installed by session.installed
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(0) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmImport by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var importing by session.importing
    var importError by remember { mutableStateOf<String?>(null) }
    var batchMode by session.batchMode
    var batchIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var batchPlan by session.plan
    var batchProgress by session.progress
    var batchResults by session.results
    val progressHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun prepareBatch(releases: List<MarketRelease>) {
        val taken = (taskNames + installed.orEmpty().values).distinct().toMutableList()
        batchPlan = releases.map { item ->
            val local = installed?.get(item.source)
            val target = local ?: availableMarketName(item.title, taken)
            if (target !in taken) taken.add(target)
            MarketBatchItem(item, target, overwrite = local != null)
        }
    }

    fun startImport(plan: List<MarketBatchItem>) {
        batchPlan = null; confirmImport = false; importing = true
        batchProgress = MarketBatchProgress(1, plan.size, plan.first().release.title, items = plan)
        scope.launch {
            val results = mutableListOf<MarketBatchResult>()
            try {
                plan.forEachIndexed { index, item ->
                    batchProgress = MarketBatchProgress(index + 1, plan.size, item.release.title, completed = results.toList(), items = plan)
                    val result = try {
                        MarketBatchResult(item, taskName = repository.importTask(item.release, item.taskName, item.overwrite) { current ->
                            progressHandler.post {
                                if (importing && batchProgress?.index == index + 1) batchProgress = batchProgress?.copy(current = current)
                            }
                        })
                    } catch (error: CancellationException) { throw error }
                    catch (error: Exception) { MarketBatchResult(item, error = error.localizedMessage ?: "导入失败，请重试") }
                    results.add(result)
                    result.taskName?.let { taskName ->
                        installed = installed.orEmpty() + (item.release.source to taskName)
                        batchIds = batchIds - item.release.source.scriptId
                    }
                }
                batchResults = results.toList()
                batchMode = results.any { it.taskName == null }
            } finally { importing = false; batchProgress = null }
        }
    }

    LaunchedEffect(refresh) {
        loading = true
        loadError = null
        try {
            val result = repository.loadWithSources()
            catalog = result.releases
            marketSources = result.sources
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loadError = error.localizedMessage ?: "请检查网络后重试"
        } finally {
            loading = false
        }
    }
    LaunchedEffect(taskNames, importing) {
        if (!importing) {
            val recentlyImported = batchResults.orEmpty().mapNotNull { it.taskName }
            installed = repository.installedTasks((taskNames + recentlyImported).distinct())
        }
    }
    LaunchedEffect(batchResults) {
        batchResults?.filter { it.taskName != null }?.forEach { result ->
            batchIds = batchIds - result.item.release.source.scriptId
            onImported(result.taskName!!)
        }
    }

    val visible = remember(catalog, query, filter) {
        catalog.orEmpty().filter { item ->
            (filter == 0 || (filter == 1) == (item.targetApp != null)) &&
                listOfNotNull(item.title, item.description, item.targetApp, item.targetPackage, item.author)
                    .any { it.contains(query.trim(), ignoreCase = true) }
        }
    }
    val selected = catalog.orEmpty().filter {
        it.source.scriptId in batchIds && BuildConfig.VERSION_CODE >= it.minAppVersionCode
    }
    val selectableIds = visible.filter { BuildConfig.VERSION_CODE >= it.minAppVersionCode }.map { it.source.scriptId }
    val allVisibleSelected = selectableIds.isNotEmpty() && selectableIds.all { it in batchIds }
    val canEnterBatch = !loading && installed != null && loadError == null && !catalog.isNullOrEmpty()

    val listBody: @Composable ColumnScope.() -> Unit = {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 40.dp)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompositionLocalProvider(LocalContentColor provides Color(AppPalette.ON_SURFACE_VARIANT)) {
                    AppIcon(R.drawable.ic_search, modifier = Modifier.size(16.dp))
                }
                Box(Modifier.weight(1f).padding(start = 8.dp)) {
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        enabled = !importing,
                        textStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(Color(AppPalette.PRIMARY)),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    "搜索脚本、应用或作者",
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            inner()
                        }
                    )
                }
            }
            if (embedded) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (batchMode) Color(AppPalette.PRIMARY_CONTAINER) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (batchMode) Color(AppPalette.PRIMARY).copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Box(
                        Modifier.heightIn(min = 40.dp)
                            .clickable(enabled = !importing && (batchMode || canEnterBatch)) {
                                batchMode = !batchMode
                                batchIds = emptyList()
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (batchMode) "取消多选" else "批量导入",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (batchMode) Color(AppPalette.PRIMARY) else Color(AppPalette.ON_SURFACE)
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("全部", "按应用", "通用").forEachIndexed { index, label ->
                    val active = filter == index
                    Box(
                        Modifier.heightIn(min = 32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Color(AppPalette.INVERSE_SURFACE) else MaterialTheme.colorScheme.surface)
                            .border(
                                1.dp,
                                if (active) Color(AppPalette.INVERSE_SURFACE) else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(50)
                            )
                            .clickable(enabled = !importing) { filter = index }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) Color.White else Color(AppPalette.ON_SURFACE_VARIANT)
                        )
                    }
                }
            }
            val shownSource = marketSources.firstOrNull { it == MarketDataSource.CNB } ?: marketSources.firstOrNull()
            shownSource?.let { StatusBadge(it.displayName) }
        }
        if (batchMode) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("已选 ${selected.size} 个", style = MaterialTheme.typography.titleSmall)
                TextButton(
                    enabled = selectableIds.isNotEmpty() && !loading && !importing,
                    onClick = {
                        batchIds = if (allVisibleSelected) batchIds - selectableIds.toSet()
                        else (batchIds + selectableIds).distinct()
                    }
                ) { Text(if (allVisibleSelected) "取消全选" else "全选当前列表", fontSize = 13.sp) }
            }
            Text(
                "可跨搜索和筛选多选；需更新助手的脚本暂不可选。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (loading && catalog == null) {
            repeat(3) { MarketSkeleton() }
        } else if (loadError != null && catalog == null) {
            EmptyState("暂时连接不上市场", "请检查网络，已有任务仍可正常使用。", R.drawable.ic_market)
            InfoNotice(loadError.orEmpty(), error = true)
            PrimaryAction("重新加载") { refresh++ }
        } else if (catalog != null && visible.isEmpty()) {
            EmptyState(
                if (catalog.isNullOrEmpty()) "暂无上架脚本" else "没有找到相关脚本",
                "试试其他关键词，或切换分类。",
                R.drawable.ic_search
            )
        }
        visible.forEach { item ->
            val checked = item.source.scriptId in batchIds
            val canSelect = BuildConfig.VERSION_CODE >= item.minAppVersionCode && installed != null && !loading
            val status = when {
                installed?.containsKey(item.source) == true -> "已导入"
                BuildConfig.VERSION_CODE < item.minAppVersionCode -> "需更新助手"
                else -> null
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (batchMode && checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp,
                border = BorderStroke(
                    if (batchMode && checked) 1.5.dp else 1.dp,
                    if (batchMode && checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !importing && (!batchMode || canSelect)) {
                            if (batchMode) batchIds = if (checked) batchIds - item.source.scriptId else batchIds + item.source.scriptId
                            else selectedId = item.source.scriptId
                        }
                        .padding(horizontal = 13.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(R.drawable.ic_code, blue = true)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(
                                item.title,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${item.author} · v${item.version}",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                        }
                        if (batchMode) Checkbox(checked, onCheckedChange = null, enabled = canSelect)
                        else if (status == null) {
                            CompositionLocalProvider(LocalContentColor provides Color(AppPalette.OUTLINE)) {
                                AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    Text(
                        item.description,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${item.targetApp ?: "通用"} · 含脚本与素材",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = Color(AppPalette.ON_SURFACE_VARIANT)
                        )
                        Spacer(Modifier.weight(1f))
                        status?.let { StatusBadge(it) }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { openMarketLink(context, "$MARKET_REPO#投稿") }) { Text("投稿说明", fontSize = 13.sp) }
            TextButton(enabled = !loading && !importing, onClick = { refresh++ }) { Text("刷新市场", fontSize = 13.sp) }
        }
    }

    if (embedded) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = listBody
            )
            if (batchMode) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 4.dp
                ) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        PrimaryAction(
                            "导入所选（${selected.size}）",
                            enabled = selected.isNotEmpty() && installed != null && !loading && !importing && loadError == null
                        ) { prepareBatch(selected) }
                    }
                }
            }
        }
    } else {
        val releaseCheck = catalog.orEmpty().firstOrNull { it.source.scriptId == selectedId }
        if (releaseCheck == null) {
            DetailPage(
                title = if (batchMode) "批量导入" else "脚本市场",
                subtitle = if (batchMode) "选择需要的社区脚本" else "好用的自动化，值得分享",
                onBack = {
                    if (!importing) {
                        if (batchMode) { batchMode = false; batchIds = emptyList() } else onBack()
                    }
                },
                actions = {
                    TextButton(
                        enabled = !importing && (batchMode || canEnterBatch),
                        onClick = { batchMode = !batchMode; batchIds = emptyList() }
                    ) { Text(if (batchMode) "取消多选" else "批量导入", fontSize = 13.sp) }
                },
                footer = {
                    if (batchMode) PrimaryAction(
                        "导入所选（${selected.size}）",
                        enabled = selected.isNotEmpty() && installed != null && !loading && !importing && loadError == null
                    ) { prepareBatch(selected) }
                },
                content = listBody
            )
        }
    }

    // 批量导入与详情页统一以 DetailPage 叠层呈现，内嵌模式下也不会丢失上下文。
    batchProgress?.let { MarketBatchProgressDialog(it); return }
    batchResults?.let { results ->
        MarketBatchResultDialog(
            results,
            onDismiss = { batchResults = null; selectedId = null },
            onRetry = { batchResults = null; startImport(results.filter { it.taskName == null }.map { it.item }) },
            onOpenTask = onOpenTask
        )
        return
    }
    batchPlan?.let { plan ->
        MarketBatchConfirmDialog(plan, onDismiss = { batchPlan = null }, onConfirm = { startImport(plan) })
        return
    }

    val release = catalog.orEmpty().firstOrNull { it.source.scriptId == selectedId } ?: return
    val localTask = installed?.get(release.source)
    val compatible = BuildConfig.VERSION_CODE >= release.minAppVersionCode
    val button = when {
        importing -> "正在导入…"
        !compatible -> "请先更新雕雕助手"
        localTask != null -> "更新本地任务"
        else -> "导入到我的任务"
    }
    val feedback = "$MARKET_REPO/issues/new".toUri().buildUpon()
        .appendQueryParameter("title", "[${release.title}] ")
        .appendQueryParameter("body", "请描述起始界面、操作步骤和实际结果。")
        .build().toString()

    DetailPage(
        title = "脚本说明",
        subtitle = "脚本市场",
        onBack = {
            if (!importing) {
                selectedId = null
                confirmImport = false
                importError = null
            }
        },
        footer = {
            PrimaryAction(
                button,
                enabled = !importing && installed != null && loadError == null
            ) {
                if (!compatible) { onUpdate(); return@PrimaryAction }
                name = localTask ?: availableMarketName(release.title, taskNames)
                importError = null
                confirmImport = true
            }
        }
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                color = Color(AppPalette.PRIMARY_CONTAINER),
                contentColor = Color(AppPalette.PRIMARY),
                shape = RoundedCornerShape(18.dp)
            ) {
                Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_code, modifier = Modifier.size(26.dp))
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(
                    release.title,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${release.author} · v${release.version}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge(release.targetApp ?: "通用")
            if (release.capabilities.isNotEmpty()) StatusBadge(release.capabilities.first())
            StatusBadge("需更新助手".takeIf { !compatible } ?: "可导入")
            StatusBadge(release.primarySource.displayName)
        }
        MarketSection("脚本介绍", release.description)
        MarketSection("使用步骤", release.usage)
        MarketSection("适配环境", "${release.targetApp ?: "通用"} · ${release.environment} · 最低助手版本号 ${release.minAppVersionCode}")
        MarketSection("脚本能力", release.capabilities.joinToString("、").ifEmpty { "无需额外权限" })
        MarketSection("更新说明", "${release.updatedAt}\n${release.changes}")
        SectionCard(Modifier.padding(top = 4.dp)) {
            DesignRow("查看源码和素材", "assistant-scripts · GitHub", R.drawable.ic_code) {
                openMarketLink(context, release.sourceUrl)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DesignRow("反馈问题", "描述设备环境和运行情况", R.drawable.ic_add) {
                openMarketLink(context, feedback)
            }
        }
        if (localTask != null) {
            TextButton(enabled = !importing, onClick = { onOpenTask(localTask) }) {
                Text("打开本地任务", fontSize = 13.sp)
            }
        }
        loadError?.let { Text("市场刷新失败。$it", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
    }

    if (confirmImport) {
        val normalized = localTask ?: name.trim()
        val validName = localTask != null || (normalized.isNotEmpty() && normalized.length <= 50 && normalized !in taskNames &&
            normalized !in listOf(".", "..") && !normalized.startsWith(".deleted-") &&
            normalized.none { it == '/' || it == '\\' || it.isISOControl() })
        ConfirmActionSheet(
            "导入到任务",
            "导入前核对任务名称与覆盖范围。",
            "确认导入",
            onDismiss = { confirmImport = false },
            enabled = validName && compatible,
            onConfirm = { if (validName && compatible) startImport(listOf(MarketBatchItem(release, normalized, localTask != null))) }
        ) {
            Text("${(release.sizeBytes + 1023) / 1024} KB", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (localTask != null) {
                Text("导入后会覆盖「$localTask」的脚本、素材和配置。", fontSize = 13.sp)
            } else {
                Text("本地任务名称", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; importError = null },
                    singleLine = true,
                    placeholder = { Text("保留原名或输入新名称", fontSize = 13.sp) },
                    enabled = !importing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
                    isError = normalized.isNotEmpty() && !validName,
                    supportingText = {
                        if (normalized in taskNames) Text("该任务名称已存在")
                        else if (normalized.isNotEmpty() && !validName) Text("请输入合法任务名，最多 50 字")
                    }
                )
            }
            importError?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** 首次目录加载时提供稳定的卡片占位，减少空白和布局跳动。 */
@Composable
private fun MarketSkeleton() {
    SectionCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(.55f, 1f, .8f).forEach { width ->
                Box(Modifier.fillMaxWidth(width).heightIn(min = 15.dp).background(Color(AppPalette.SURFACE_CONTAINER), RoundedCornerShape(6.dp)))
            }
        }
    }
}

@Composable
private fun MarketSection(title: String, body: String) {
    Surface(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            SelectionContainer {
                Text(
                    body,
                    Modifier.padding(top = 8.dp),
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun availableMarketName(base: String, taken: List<String>): String {
    val clean = base.replace('/', '_').replace('\\', '_').filterNot { it.isISOControl() }.trim().take(50)
    val initial = clean.takeUnless { it.isBlank() || it == "." || it == ".." || it.startsWith(".deleted-") } ?: "市场脚本"
    if (initial !in taken) return initial
    return generateSequence(2) { it + 1 }.map {
        val suffix = " ($it)"
        initial.take(50 - suffix.length) + suffix
    }.first { it !in taken }
}

private fun openMarketLink(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有可打开链接的浏览器", Toast.LENGTH_SHORT).show()
    }
}
