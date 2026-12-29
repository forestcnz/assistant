package com.forest.android.assistant

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.forest.android.assistant.core.flow.FlowCompiler
import com.forest.android.assistant.core.flow.FlowTemplates
import com.forest.android.assistant.ui.ActionSheet
import com.forest.android.assistant.ui.AppBackButton
import com.forest.android.assistant.ui.AppIcon
import com.forest.android.assistant.ui.AppPalette
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.ConfirmActionSheet
import com.forest.android.assistant.ui.DesignRow
import com.forest.android.assistant.ui.EmptyState
import com.forest.android.assistant.ui.ScriptTheme
import com.forest.android.assistant.ui.SecondaryAction
import com.forest.android.assistant.ui.SectionCard
import com.forest.android.assistant.ui.StatusBadge
import com.forest.android.assistant.ui.AppToast as Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 常用模板管理：列出、新建、编辑名称与说明、删除，并进入原生流程编辑器编排模板。 */
class TemplateManagerActivity : ComponentActivity() {
    private data class TemplateForm(val id: String?, val revision: Long, val name: String, val description: String)

    private var templates by mutableStateOf(emptyList<FlowTemplates.Info>())
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private var form by mutableStateOf<TemplateForm?>(null)
    private var formBusy by mutableStateOf(false)
    private var formError by mutableStateOf<String?>(null)
    private var menuTemplate by mutableStateOf<FlowTemplates.Info?>(null)
    private var deleteTarget by mutableStateOf<FlowTemplates.Info?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ScriptTheme {
                TemplateManagerScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { FlowTemplates.list(this@TemplateManagerActivity) }
            }
            result.onSuccess {
                templates = it
                error = null
            }.onFailure { error = it.message ?: "读取模板失败" }
            loading = false
        }
    }

    private fun openTemplate(id: String) {
        startActivity(Intent(this, FlowEditorActivity::class.java)
            .putExtra(FlowEditorActivity.EXTRA_TEMPLATE, id))
    }

    private fun submitForm(name: String, description: String) {
        val target = form ?: return
        if (formBusy) return
        formBusy = true
        formError = null
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (target.id == null) {
                        FlowTemplates.create(this@TemplateManagerActivity, name, description,
                            FlowCompiler.initialDocument(), null, null)
                    } else {
                        FlowTemplates.update(this@TemplateManagerActivity, target.id, target.revision, name, description)
                    }
                }
            }
            formBusy = false
            result.onSuccess { info ->
                val created = target.id == null
                form = null
                formError = null
                toast(if (created) "模板已创建，可直接编辑" else "模板设置已保存")
                refresh()
                if (created) openTemplate(info.id)
            }.onFailure { formError = it.message ?: "保存模板失败" }
        }
    }

    private fun deleteTemplate(info: FlowTemplates.Info) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { FlowTemplates.delete(this@TemplateManagerActivity, info.id, info.revision) }
            }
            busy = false
            deleteTarget = null
            result.onSuccess {
                toast("模板已删除")
                refresh()
            }.onFailure {
                toast(it.message ?: "删除模板失败", long = true)
                refresh()
            }
        }
    }

    private fun toast(message: String, long: Boolean = false) {
        Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun TemplateManagerScreen() {
        BackHandler { if (!busy) finish() }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                Surface(color = MaterialTheme.colorScheme.background) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            titleContentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        navigationIcon = {
                            AppBackButton(onClick = { if (!busy) finish() },
                                modifier = Modifier.padding(start = 8.dp))
                        },
                        title = {
                            Column(Modifier.padding(start = 8.dp)) {
                                Text("模板管理", fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                                Text("${templates.size} 个常用模板 · 本机保存", fontSize = 12.sp, lineHeight = 16.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        actions = {
                            Box(Modifier.padding(end = 14.dp).size(36.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                                .clickable(enabled = !busy) {
                                    formError = null
                                    form = TemplateForm(null, 0, "", "")
                                }, contentAlignment = Alignment.Center) {
                                AppIcon(R.drawable.ic_add, "新建模板", Modifier.size(19.dp))
                            }
                        }
                    )
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
                    when {
                        loading && templates.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
                        }
                        error != null && templates.isEmpty() -> Column(
                            Modifier.fillMaxSize().padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text("无法读取模板", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(error.orEmpty(), fontSize = 12.sp, lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
                            SecondaryAction("重试") { refresh() }
                        }
                        templates.isEmpty() -> Box(Modifier.fillMaxSize().padding(18.dp)) {
                            EmptyState("还没有常用模板", "把常用步骤保存为模板，或新建一个模板开始编排。",
                                R.drawable.ic_flow, "新建模板") {
                                formError = null
                                form = TemplateForm(null, 0, "", "")
                            }
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Row(Modifier.fillMaxWidth().padding(bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("点击模板编辑流程，右侧操作可修改名称或删除", fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f))
                                    if (error != null) TextButton(onClick = { refresh() }) {
                                        Text("刷新", fontSize = 12.sp)
                                    }
                                }
                            }
                            items(templates, key = { it.id }) { info ->
                                TemplateRow(info, busy, onOpen = { openTemplate(info.id) },
                                    onMenu = { menuTemplate = info })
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
                        form = TemplateForm(info.id, info.revision, info.name, info.description)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DesignRow("删除模板", "已插入任务的步骤会保留", R.drawable.ic_stop, compact = true) {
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
                onConfirm = { name, description -> submitForm(name, description) }
            )
        }
        deleteTarget?.let { info ->
            ConfirmActionSheet(
                title = "删除模板",
                message = "确定删除「${info.name}」？已插入任务中的步骤会保留，模板素材会一并删除。此操作无法撤销。",
                confirmLabel = if (busy) "正在删除…" else "删除模板",
                onDismiss = { if (!busy) deleteTarget = null },
                onConfirm = { deleteTemplate(info) },
                danger = true,
                busy = busy,
                enabled = !busy
            )
        }
    }

    @Composable
    private fun TemplateRow(
        info: FlowTemplates.Info,
        busy: Boolean,
        onOpen: () -> Unit,
        onMenu: () -> Unit
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable(enabled = !busy, onClick = onOpen),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 1.dp,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FlowIconTile("sequence", small = false)
                Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
                    Text(info.name, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        info.description.ifBlank {
                            if (info.nodeCount > 0) "${info.nodeCount} 个步骤" else "空模板，点击编辑"
                        },
                        fontSize = 12.sp, lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)
                    )
                }
                StatusBadge(if (info.nodeCount > 0) "${info.nodeCount} 步" else "空模板")
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !busy, onClick = onMenu), contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_more, "模板操作", Modifier.size(16.dp))
                }
            }
        }
    }
}
