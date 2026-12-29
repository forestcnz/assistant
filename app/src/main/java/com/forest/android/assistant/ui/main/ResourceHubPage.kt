package com.forest.android.assistant.ui.main

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import com.forest.android.assistant.FlowEditorActivity
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.R
import com.forest.android.assistant.TemplateInfoSheet
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.flow.FlowCompiler
import com.forest.android.assistant.core.flow.FlowTemplates
import com.forest.android.assistant.core.recording.RecordingService
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.exportAllTasks
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AppToast as Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 资源库：集中收纳「脚本市场」「常用模板」「备份与维护」三大高频能力。 */
@Composable
internal fun MainActivity.ResourceHubPage() {
    val runState by ScriptRunner.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        PageHeading("资源库", "脚本市场、常用模板与备份维护", compact = true)
        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            SegmentedTabs(
                options = listOf("脚本市场", "常用模板", "备份与维护"),
                selectedIndex = resourceHubTab
            ) { resourceHubTab = it }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (resourceHubTab) {
                0 -> ScriptMarketContent(
                    taskNames = tasks.map { it.name },
                    embedded = true,
                    onImported = { name ->
                        taskMetadataVersion++
                        ScriptRunner.appendLog("已从脚本市场导入任务: $name")
                        lifecycleScope.launch {
                            tasks = withContext(Dispatchers.IO) { TaskManager.listTasks(this@ResourceHubPage) }
                        }
                    },
                    onOpenTask = { name ->
                        menuTask = name
                        lifecycleScope.launch {
                            tasks = withContext(Dispatchers.IO) { TaskManager.listTasks(this@ResourceHubPage) }
                        }
                    },
                    onUpdate = { showAppUpdate = true }
                )
                1 -> EmbeddedTemplatesTab()
                else -> Column(
                    Modifier.fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    TransferContent(
                        taskCount = tasks.size,
                        busy = taskTransferBusy,
                        canClear = tasks.isNotEmpty() && !runState.running && !RecordingService.active &&
                            !taskTransferBusy && !taskMutationBusy,
                        onImport = {
                            importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        },
                        onExport = { exportAllTasks() },
                        onRecompile = { showRecompileFlowsDialog = true },
                        onClear = { showClearTasksDialog = true }
                    )
                }
            }
        }
    }
}

private data class EmbeddedTemplateForm(
    val id: String?,
    val revision: Long,
    val name: String,
    val description: String
)

@Composable
private fun MainActivity.EmbeddedTemplatesTab() {
    var templates by remember { mutableStateOf(emptyList<FlowTemplates.Info>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var form by remember { mutableStateOf<EmbeddedTemplateForm?>(null) }
    var formBusy by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var menuTemplate by remember { mutableStateOf<FlowTemplates.Info?>(null) }
    var deleteTarget by remember { mutableStateOf<FlowTemplates.Info?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }

    fun openTemplate(id: String) {
        startActivity(
            Intent(this@EmbeddedTemplatesTab, FlowEditorActivity::class.java)
                .putExtra(FlowEditorActivity.EXTRA_TEMPLATE, id)
        )
    }

    LaunchedEffect(refreshTick) {
        val result = withContext(Dispatchers.IO) {
            runCatching { FlowTemplates.list(this@EmbeddedTemplatesTab) }
        }
        result.onSuccess {
            templates = it
            error = null
        }.onFailure { error = it.message ?: "读取模板失败" }
        loading = false
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "共享流程模板（${templates.size} 个）· 本机与 Web 共用",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(AppPalette.PRIMARY_CONTAINER),
                contentColor = Color(AppPalette.PRIMARY)
            ) {
                Row(
                    Modifier.heightIn(min = 34.dp)
                        .clickable(enabled = !busy) {
                            formError = null
                            form = EmbeddedTemplateForm(null, 0, "", "")
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppIcon(R.drawable.ic_add, null, Modifier.size(16.dp))
                    Text("新建模板", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        when {
            loading && templates.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
            }
            error != null && templates.isEmpty() -> Column(
                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                InfoNotice(error.orEmpty(), error = true)
                SecondaryAction("重试") { refreshTick++ }
            }
            templates.isEmpty() -> EmptyState(
                "还没有常用模板",
                "把常用步骤保存为模板，或新建一个模板开始编排。",
                R.drawable.ic_flow,
                "新建模板"
            ) {
                formError = null
                form = EmbeddedTemplateForm(null, 0, "", "")
            }
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                items(templates, key = { it.id }) { info ->
                    Surface(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = !busy) { openTemplate(info.id) },
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 1.dp,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 13.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconTile(R.drawable.ic_flow, warm = true)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(
                                    info.name,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    info.description.ifBlank {
                                        if (info.nodeCount > 0) "${info.nodeCount} 个步骤" else "空模板，点击编辑"
                                    },
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            StatusBadge(if (info.nodeCount > 0) "${info.nodeCount} 步" else "空模板")
                            Box(
                                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !busy) { menuTemplate = info },
                                contentAlignment = Alignment.Center
                            ) {
                                AppIcon(R.drawable.ic_more, "模板操作", Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    menuTemplate?.let { info ->
        ActionSheet(title = "模板操作", onDismiss = { menuTemplate = null }) {
            SectionCard {
                DesignRow("编辑流程", "步骤、参数与模板素材", R.drawable.ic_flow, compact = true) {
                    menuTemplate = null
                    openTemplate(info.id)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DesignRow("编辑名称与说明", info.name, R.drawable.ic_edit, compact = true) {
                    menuTemplate = null
                    formError = null
                    form = EmbeddedTemplateForm(info.id, info.revision, info.name, info.description)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DesignRow("删除模板", "已插入任务的步骤会保留", R.drawable.ic_clear_tasks, compact = true, danger = true) {
                    menuTemplate = null
                    deleteTarget = info
                }
            }
        }
    }

    form?.let { target ->
        TemplateInfoSheet(
            title = if (target.id == null) "新建模板" else "模板设置",
            subtitle = if (target.id == null) "模板保存在本机，所有任务均可使用" else target.name,
            initialName = target.name,
            initialDescription = target.description,
            confirmLabel = if (target.id == null) "创建" else "保存设置",
            busy = formBusy,
            error = formError,
            onDismiss = { if (!formBusy) { form = null; formError = null } },
            onConfirm = { name, description ->
                if (formBusy) return@TemplateInfoSheet
                formBusy = true
                formError = null
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            if (target.id == null) {
                                FlowTemplates.create(
                                    this@EmbeddedTemplatesTab, name, description,
                                    FlowCompiler.initialDocument(), null, null
                                )
                            } else {
                                FlowTemplates.update(
                                    this@EmbeddedTemplatesTab, target.id, target.revision, name, description
                                )
                            }
                        }
                    }
                    formBusy = false
                    result.onSuccess { info ->
                        val created = target.id == null
                        form = null
                        formError = null
                        Toast.makeText(
                            this@EmbeddedTemplatesTab,
                            if (created) "模板已创建，可直接编辑" else "模板设置已保存",
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshTick++
                        if (created) openTemplate(info.id)
                    }.onFailure { formError = it.message ?: "保存模板失败" }
                }
            }
        )
    }

    deleteTarget?.let { info ->
        ConfirmActionSheet(
            title = "删除模板",
            message = "确定删除「${info.name}」？已插入任务中的步骤会保留，模板素材会一并删除。此操作无法撤销。",
            confirmLabel = if (busy) "正在删除…" else "删除模板",
            onDismiss = { if (!busy) deleteTarget = null },
            onConfirm = {
                if (busy) return@ConfirmActionSheet
                busy = true
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { FlowTemplates.delete(this@EmbeddedTemplatesTab, info.id, info.revision) }
                    }
                    busy = false
                    deleteTarget = null
                    result.onSuccess {
                        Toast.makeText(this@EmbeddedTemplatesTab, "模板已删除", Toast.LENGTH_SHORT).show()
                        refreshTick++
                    }.onFailure {
                        Toast.makeText(this@EmbeddedTemplatesTab, it.message ?: "删除模板失败", Toast.LENGTH_LONG).show()
                        refreshTick++
                    }
                }
            },
            danger = true,
            busy = busy,
            enabled = !busy
        )
    }
}
