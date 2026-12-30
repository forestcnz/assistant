package com.forest.android.assistant

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.flow.FlowCompiler
import com.forest.android.assistant.core.flow.FlowDocument
import com.forest.android.assistant.core.flow.FlowModuleCatalog
import com.forest.android.assistant.core.flow.FlowSnippets
import com.forest.android.assistant.core.flow.FlowTemplates
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.ui.ActionSheet
import com.forest.android.assistant.ui.AppIcon
import com.forest.android.assistant.ui.AppPalette
import com.forest.android.assistant.ui.AppPillSwitch
import com.forest.android.assistant.ui.AppSheetDragHandle
import com.forest.android.assistant.ui.AppTopBar
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AssetThumbnail
import com.forest.android.assistant.ui.CompactActionPill
import com.forest.android.assistant.ui.ConfirmActionSheet
import com.forest.android.assistant.ui.DesignField
import com.forest.android.assistant.ui.DesignRow
import com.forest.android.assistant.ui.EmptyState
import com.forest.android.assistant.ui.InfoNotice
import com.forest.android.assistant.ui.PillTone
import com.forest.android.assistant.ui.ScriptTheme
import com.forest.android.assistant.ui.SecondaryAction
import com.forest.android.assistant.ui.SectionCard
import com.forest.android.assistant.ui.SegmentedTabs
import com.forest.android.assistant.ui.StatusBadge
import com.forest.android.assistant.ui.WrapChoiceGroup
import com.forest.android.assistant.ui.AppToast as Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 原生流程编辑器的插入目标；index 使用大纲生成时的数组长度，插入时会再次夹取。 */
internal data class FlowInsertTarget(
    val parentId: String?,
    val slot: String,
    val index: Int,
    val label: String
)

/** 图片选择目标：普通 asset 字段，或多图匹配中的某一项。 */
internal data class FlowImageTarget(
    val nodeId: String,
    val field: String,
    val imageIndex: Int = -1,
    val label: String = "选择图片素材"
)

/** 拖拽落点提示样式：插入行整行高亮，步骤行在顶部或底部画插入线。 */
private enum class FlowDropIndicator { BEFORE, AFTER, INSERT }

/** 原生模块库顶部分类：基础模块、常用模板与录制代码片段。 */
private enum class FlowLibraryTab { MODULES, TEMPLATES, SNIPPETS }

/** 一次拖拽解析出的合法落点；index 沿用移动前列表下标，与 FlowDocument.moveTo 一致。 */
private data class FlowDropTarget(
    val parentId: String?,
    val slot: String,
    val index: Int,
    val label: String,
    val rowKey: String,
    val indicator: FlowDropIndicator
)

/** 旋转屏幕后保留未保存的流程和当前展开的页面。 */
internal class FlowEditorDraft : ViewModel() {
    var taskName by mutableStateOf("")
    var document by mutableStateOf<FlowDocument?>(null)
    var sourceModified by mutableStateOf(0L)
    var dirty by mutableStateOf(false)
    var version by mutableStateOf(0)
    var loading by mutableStateOf(true)
    var loaded by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var saving by mutableStateOf(false)
    var assets by mutableStateOf(emptyList<TaskManager.ImageInfo>())
    var editingId by mutableStateOf<String?>(null)
    var insertTarget by mutableStateOf<FlowInsertTarget?>(null)
    var imageTarget by mutableStateOf<FlowImageTarget?>(null)
    var pendingImageTarget by mutableStateOf<FlowImageTarget?>(null)
    var actionId by mutableStateOf<String?>(null)
    var moveId by mutableStateOf<String?>(null)
    var convertId by mutableStateOf<String?>(null)
    var deleteId by mutableStateOf<String?>(null)
    var showLeaveDialog by mutableStateOf(false)
    var libraryCategory by mutableStateOf(FlowModuleCatalog.Category.COMMON)
    /** 原生模块库里的代码片段列表与加载状态。 */
    var snippets by mutableStateOf(emptyList<FlowSnippets.Info>())
    var snippetsLoading by mutableStateOf(false)
    var snippetsError by mutableStateOf<String?>(null)
    /** 原生模块库里的常用模板列表与加载状态。 */
    var templates by mutableStateOf(emptyList<FlowTemplates.Info>())
    var templatesLoading by mutableStateOf(false)
    var templatesError by mutableStateOf<String?>(null)
    /** 模板模式下用于并发保存校验的版本号与名称。 */
    var templateRevision by mutableStateOf(0L)
    var templateName by mutableStateOf("")
    /** 选中步骤「保存为模板」时的节点与表单状态。 */
    var templateSaveNodeId by mutableStateOf<String?>(null)
    var templateSaveBusy by mutableStateOf(false)
    var templateSaveError by mutableStateOf<String?>(null)
    var importing by mutableStateOf(false)
    /** 当前会话折叠的容器 ID；只影响大纲显示，不写入 flow.json。 */
    var collapsedIds by mutableStateOf<Set<String>>(emptySet())
    /** 大纲滚动位置；进入参数页时列表会被销毁，放在这里才能在返回后停留在原来的位置。 */
    val listState = LazyListState()
    /** 返回大纲后需要滚动到的步骤 ID；新增或复制步骤时用于定位新节点。 */
    var outlineFocusId by mutableStateOf<String?>(null)
}

/**
 * 原生流程编辑页：用编号、缩进和容器标签表达执行顺序。
 * 保存仍走 FlowCompiler.save，保证 flow.json / task.js 与 Web 完全兼容。
 */
class FlowEditorActivity : ComponentActivity() {

    internal val draft by lazy { ViewModelProvider(this)[FlowEditorDraft::class.java] }
    internal val taskName: String by lazy { intent.getStringExtra(EXTRA_TASK).orEmpty() }
    /** 传入模板 ID 时编辑 .flow-templates/<id>/，否则编辑普通流程任务。 */
    internal val templateId: String? by lazy { intent.getStringExtra(EXTRA_TEMPLATE)?.takeIf { it.isNotBlank() } }
    internal val resourceName: String by lazy { templateId?.let { FlowTemplates.resourceName(it) } ?: taskName }
    internal val editorName: String get() = if (templateId != null) draft.templateName.ifBlank { "模板" } else taskName

    private val importImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        importPickedImage(uri)
    }

    private val templateManagerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        lifecycleScope.launch { loadTemplates() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (draft.taskName.isBlank()) draft.taskName = resourceName
        setContent {
            ScriptTheme {
                FlowEditorScreen()
            }
        }
        if (!draft.loaded && draft.error == null) lifecycleScope.launch { loadDocument() }
    }

    private suspend fun loadDocument() {
        draft.loading = true
        draft.error = null
        val editingTemplate = templateId
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (editingTemplate != null) {
                    val info = FlowTemplates.get(this@FlowEditorActivity, editingTemplate)
                    val file = FlowCompiler.sourceFile(this@FlowEditorActivity, FlowTemplates.resourceName(editingTemplate))
                    check(file.isFile) { "模板流程不存在，请刷新后重试。" }
                    val document = FlowDocument.parse(file.readText())
                    Triple(document, file.lastModified(), info)
                } else {
                    val file = FlowCompiler.sourceFile(this@FlowEditorActivity, taskName)
                    check(file.isFile) { "这个任务不是流程任务，可能已转为普通脚本。" }
                    val document = FlowDocument.parse(file.readText())
                    Triple(document, file.lastModified(), null)
                }
            }
        }
        result.onSuccess { (document, modified, template) ->
            draft.document = document
            draft.sourceModified = modified
            if (template != null) {
                draft.templateRevision = template.revision
                draft.templateName = template.name
            }
            draft.loaded = true
            draft.loading = false
            draft.collapsedIds = emptySet()
            refreshAssets()
        }.onFailure {
            draft.error = it.message ?: if (editingTemplate != null) "读取模板失败" else "读取流程失败"
            draft.loading = false
        }
    }

    internal suspend fun refreshAssets() {
        val list = withContext(Dispatchers.IO) { TaskManager.imageInfos(this@FlowEditorActivity, resourceName) }
        draft.assets = list
    }

    /** 读取代码片段库；原生流程编辑器模块库切到片段页时调用。 */
    internal suspend fun loadSnippets() {
        draft.snippetsLoading = true
        draft.snippetsError = null
        val result = withContext(Dispatchers.IO) { runCatching { FlowSnippets.list(this@FlowEditorActivity) } }
        result.onSuccess { draft.snippets = it }
            .onFailure { draft.snippetsError = it.message ?: "读取代码片段失败" }
        draft.snippetsLoading = false
    }

    /** 读取常用模板库；原生流程编辑器模块库切到模板页时调用。 */
    internal suspend fun loadTemplates() {
        draft.templatesLoading = true
        draft.templatesError = null
        val result = withContext(Dispatchers.IO) { runCatching { FlowTemplates.list(this@FlowEditorActivity) } }
        result.onSuccess { draft.templates = it }
            .onFailure { draft.templatesError = it.message ?: "读取模板失败" }
        draft.templatesLoading = false
    }

    /** 把片段插入指定位置；素材先复制到当前任务或模板，再为节点生成新 ID。 */
    private fun insertSnippet(target: FlowInsertTarget, info: FlowSnippets.Info) {
        if (ScriptRunner.state.value.running) {
            toast("请先停止运行")
            return
        }
        val currentTemplate = templateId
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    FlowSnippets.insert(this@FlowEditorActivity, info.id,
                        if (currentTemplate == null) taskName else null, currentTemplate)
                }
            }
            result.onSuccess { document ->
                val nodes = document.optJSONArray("nodes") ?: JSONArray()
                if (nodes.length() == 0) {
                    toast("代码片段中没有可插入的步骤")
                    return@onSuccess
                }
                var firstId: String? = null
                val added = mutate { current ->
                    val inserted = current.insertAll(target.parentId, target.slot, target.index, nodes)
                    firstId = inserted.firstOrNull()?.node?.optString("id")
                }
                if (added) {
                    draft.insertTarget = null
                    expandPath(target.parentId)
                    refreshAssets()
                    firstId?.let {
                        // 插入代码片段后停留在流程大纲，只定位新顺序组，不进入步骤参数编辑页。
                        draft.outlineFocusId = it
                    }
                }
            }.onFailure { toast(it.message ?: "插入代码片段失败", long = true) }
        }
    }

    /** 把常用模板插入指定位置；按原结构插入，不额外包裹顺序组。 */
    private fun insertTemplate(target: FlowInsertTarget, info: FlowTemplates.Info) {
        if (ScriptRunner.state.value.running) {
            toast("请先停止运行")
            return
        }
        val currentTemplate = templateId
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    FlowTemplates.insert(this@FlowEditorActivity, info.id,
                        if (currentTemplate == null) taskName else null, currentTemplate)
                }
            }
            result.onSuccess { document ->
                val nodes = document.optJSONArray("nodes") ?: JSONArray()
                if (nodes.length() == 0) {
                    toast("模板中没有可插入的步骤")
                    return@onSuccess
                }
                var firstId: String? = null
                val added = mutate { current ->
                    val inserted = current.insertAll(target.parentId, target.slot, target.index, nodes)
                    firstId = inserted.firstOrNull()?.node?.optString("id")
                }
                if (added) {
                    draft.insertTarget = null
                    expandPath(target.parentId)
                    refreshAssets()
                    firstId?.let { draft.outlineFocusId = it }
                    toast("已插入模板「${info.name}」")
                }
            }.onFailure { toast(it.message ?: "插入模板失败", long = true) }
        }
    }

    /** 把当前选中的步骤（含子树）保存为常用模板，素材从当前任务或模板复制。 */
    internal fun saveNodeAsTemplate(nodeId: String, name: String, description: String) {
        if (draft.templateSaveBusy) return
        val node = draft.document?.find(nodeId)?.node ?: return
        draft.templateSaveBusy = true
        draft.templateSaveError = null
        val source = JSONObject().put("schemaVersion", 1)
            .put("nodes", JSONArray().put(JSONObject(node.toString()))).toString()
        val sourceTask = if (templateId == null) taskName else null
        val sourceTemplate = templateId
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    FlowTemplates.create(this@FlowEditorActivity, name, description, source, sourceTask, sourceTemplate)
                }
            }
            draft.templateSaveBusy = false
            result.onSuccess { info ->
                draft.templateSaveNodeId = null
                draft.templateSaveError = null
                toast("已保存为模板「${info.name}」")
            }.onFailure { draft.templateSaveError = it.message ?: "保存模板失败" }
        }
    }

    /** 所有结构修改都经过这里；运行期间只允许查看。 */
    internal fun mutate(block: (FlowDocument) -> Unit): Boolean {
        if (ScriptRunner.state.value.running) {
            toast("请先停止运行")
            return false
        }
        val document = draft.document ?: return false
        block(document)
        draft.dirty = true
        draft.version++
        return true
    }

    /** 切换容器折叠状态；只改变大纲显示，不改流程内容。 */
    internal fun toggleCollapsed(id: String) {
        draft.collapsedIds = if (id in draft.collapsedIds) draft.collapsedIds - id else draft.collapsedIds + id
    }

    /** 展开目标容器及其所有上级容器，确保新步骤返回大纲后可见。 */
    internal fun expandPath(parentId: String?) {
        var current = parentId
        while (current != null) {
            draft.collapsedIds = draft.collapsedIds - current
            current = draft.document?.find(current)?.parentId
        }
    }

    internal fun save() {
        val document = draft.document ?: return
        if (draft.saving) return
        if (!draft.dirty) {
            toast("没有需要保存的修改")
            return
        }
        if (ScriptRunner.state.value.running) {
            toast("请先停止运行")
            return
        }
        draft.saving = true
        val source = document.serialize()
        val expected = draft.sourceModified
        val editingTemplate = templateId
        val expectedRevision = draft.templateRevision
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (editingTemplate != null) {
                        val info = FlowTemplates.save(this@FlowEditorActivity, editingTemplate, expectedRevision, source)
                        info to FlowCompiler.sourceModified(this@FlowEditorActivity, resourceName)
                    } else {
                        FlowCompiler.save(this@FlowEditorActivity, taskName, source, expected)
                        null to FlowCompiler.sourceModified(this@FlowEditorActivity, taskName)
                    }
                }
            }
            draft.saving = false
            result.onSuccess { (info, modified) ->
                if (info != null) {
                    draft.templateRevision = info.revision
                    draft.templateName = info.name
                }
                draft.sourceModified = modified
                draft.dirty = false
                toast(if (editingTemplate != null) "已保存模板" else "已保存流程")
            }.onFailure {
                val message = it.message.orEmpty()
                toast(
                    if (message.startsWith("未知模块：")) {
                        "包含 App 暂不支持的模块「${message.removePrefix("未知模块：")}」，请前往 Web 编辑器修改后再保存"
                    } else message.ifBlank { "保存失败" },
                    long = true
                )
            }
        }
    }

    private fun importPickedImage(uri: Uri) {
        val target = draft.pendingImageTarget ?: draft.imageTarget
        val editingTemplate = templateId
        val expectedRevision = draft.templateRevision
        draft.importing = true
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                TaskManager.importImage(this@FlowEditorActivity, resourceName, uri)
            }
            if (file != null && editingTemplate != null) {
                // 模板图片变更会推进版本号，避免随后保存流程时误判为其他端修改。
                runCatching {
                    withContext(Dispatchers.IO) {
                        FlowTemplates.touch(this@FlowEditorActivity, editingTemplate, expectedRevision)
                    }
                }.onSuccess {
                    draft.templateRevision = it.revision
                    draft.templateName = it.name
                }.onFailure {
                    toast(it.message ?: "模板已被修改，请重新打开后再保存", long = true)
                }
            }
            refreshAssets()
            draft.importing = false
            if (file == null) {
                toast("导入图片失败", long = true)
            } else {
                if (target != null) setImage(target, file.name)
                draft.imageTarget = null
                draft.pendingImageTarget = null
                toast("已导入 ${file.name}")
            }
        }
    }

    internal fun setImage(target: FlowImageTarget, name: String) {
        mutate { document ->
            val node = document.find(target.nodeId)?.node ?: return@mutate
            val props = FlowModuleCatalog.editableProps(node)
            if (target.imageIndex >= 0) {
                val images = props.optJSONArray("images") ?: node.optJSONArray("images") ?: JSONArray()
                while (images.length() <= target.imageIndex) images.put(JSONObject())
                images.getJSONObject(target.imageIndex).put("asset", name)
                FlowModuleCatalog.putProperty(node, "images", images)
            } else {
                FlowModuleCatalog.putProperty(node, target.field, name)
            }
        }
    }

    /** 将找图类步骤就地转换为其他找图组件，并提示保留情况。 */
    internal fun convertImageNode(id: String, targetType: String): Boolean {
        val currentType = draft.document?.find(id)?.node?.optString("type") ?: return false
        if (currentType == targetType ||
            !FlowModuleCatalog.isConvertibleImageType(currentType) ||
            !FlowModuleCatalog.isConvertibleImageType(targetType)
        ) return false
        var result: FlowModuleCatalog.ImageConversionResult? = null
        val updated = mutate { document ->
            result = document.convertImageNode(id, targetType)
        }
        val converted = result
        if (!updated || converted?.converted != true) return false
        val label = FlowModuleCatalog.byKey[targetType]?.label ?: targetType
        toast(
            if (converted.collapsedMultipleImages) "已转换为「$label」（已保留第 1 张图片）"
            else "已转换为「$label」"
        )
        return true
    }

    /** 统计图片分支下的命中项数量。 */
    internal fun switchCaseCount(document: FlowDocument, switchId: String): Int {
        val children = document.find(switchId)?.node?.optJSONArray("children") ?: return 0
        return (0 until children.length()).count { children.optJSONObject(it)?.optString("type") == "switchCase" }
    }

    /** 图片分支至少保留 1 个命中项；其他步骤均可删除。 */
    internal fun canDeleteNode(document: FlowDocument, id: String): Boolean {
        val location = document.find(id) ?: return false
        if (location.node.optString("type") != "switchCase") return true
        val parentId = location.parentId ?: return true
        return switchCaseCount(document, parentId) > 1
    }

    /** 图片分支最多支持 20 个命中项；其他步骤均可复制。 */
    internal fun canDuplicateNode(document: FlowDocument, id: String): Boolean {
        val location = document.find(id) ?: return false
        if (location.node.optString("type") != "switchCase") return true
        val parentId = location.parentId ?: return true
        return switchCaseCount(document, parentId) < 20
    }

    /** 在图片分支末尾新增一个命中项并打开其参数页。 */
    internal fun addSwitchCase(switchId: String) {
        if (ScriptRunner.state.value.running) {
            toast("请先停止运行")
            return
        }
        val doc = draft.document ?: return
        if (switchCaseCount(doc, switchId) >= 20) {
            toast("图片分支最多支持 20 个命中项")
            return
        }
        var newId: String? = null
        val added = mutate { document ->
            val count = document.find(switchId)?.node?.optJSONArray("children")?.length() ?: 0
            val item = FlowModuleCatalog.createSwitchCase()
            document.insert(switchId, "children", count, item)
            newId = item.optString("id")
        }
        if (added) {
            expandPath(switchId)
            newId?.let {
                draft.editingId = it
                draft.outlineFocusId = it
            }
        }
    }

    internal fun openImagePicker(target: FlowImageTarget) {
        if (ScriptRunner.state.value.running) {
            toast("请先停止运行")
            return
        }
        draft.imageTarget = target
        lifecycleScope.launch { refreshAssets() }
    }

    internal fun imageValue(target: FlowImageTarget): String {
        val node = draft.document?.find(target.nodeId)?.node ?: return ""
        val props = FlowModuleCatalog.properties(node)
        return if (target.imageIndex >= 0) {
            props.optJSONArray("images")?.optJSONObject(target.imageIndex)?.optString("asset").orEmpty()
        } else props.optString(target.field)
    }

    internal fun launchImageImport() {
        draft.pendingImageTarget = draft.imageTarget
        importImageLauncher.launch("image/*")
    }

    private fun requestFinish() {
        if (draft.saving) return
        if (draft.dirty) draft.showLeaveDialog = true else finish()
    }

    internal fun toast(message: String, long: Boolean = false) {
        Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun FlowEditorScreen() {
        val runState by ScriptRunner.state.collectAsState()
        val running = runState.running
        val listState = draft.listState
        val haptics = LocalHapticFeedback.current
        // 拖拽状态只保存在当前页面：长按步骤图标开始，松手后一次性写入流程文档。
        var listTop by remember { mutableFloatStateOf(0f) }
        var draggingId by remember { mutableStateOf<String?>(null) }
        var dragPointerY by remember { mutableFloatStateOf(0f) }
        var dropTarget by remember { mutableStateOf<FlowDropTarget?>(null) }
        // 拖动落点后恢复原滚动位置，避免被移动的步骤被滚到屏幕顶部。
        var pendingScrollRestore by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        // 运行开始或页面只读时取消未完成的拖拽，避免高亮残留。
        LaunchedEffect(running) {
            if (running) {
                draggingId = null
                dropTarget = null
            }
        }
        val editingId = draft.editingId
        if (editingId != null) {
            FlowParamsScreen()
            return
        }
        BackHandler { requestFinish() }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                val canSave = !running && !draft.saving
                AppTopBar(
                    title = if (templateId != null) "模板编辑" else "流程编辑",
                    subtitle = "$editorName · " + when {
                        running && runState.paused -> "已暂停 · 只读"
                        running -> "运行中 · 只读"
                        draft.dirty -> "有未保存修改"
                        else -> "已保存"
                    },
                    onBack = { requestFinish() },
                    actions = {
                        CompactActionPill(
                            label = if (draft.saving) "保存中…" else if (templateId != null) "保存模板" else "保存",
                            enabled = canSave,
                            tone = if (draft.dirty || !canSave) PillTone.PRIMARY else PillTone.SOFT,
                            onClick = { save() }
                        )
                    }
                )
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
                val document = draft.document
                if (document != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${document.stepCount()} 个步骤 · ${document.containerCount()} 个容器",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        StatusBadge(if (running) "运行中" else "未运行", warning = running)
                    }
                }
                if (running) {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        InfoNotice("任务正在运行。为避免运行中的脚本与流程不一致，当前只能查看；停止后可继续编辑。",
                            warning = true, compact = true)
                    }
                }
                when {
                    draft.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
                    }
                    draft.error != null -> FlowLoadError(draft.error.orEmpty())
                    else -> {
                        val rows = remember(draft.version, draft.document, draft.collapsedIds) {
                            draft.document?.let { outlineRows(it, draft.collapsedIds) }.orEmpty()
                        }
                        // 新增或复制步骤后返回大纲时滚动到新节点；普通编辑不设置目标，直接复用上次滚动位置。
                        val focusId = draft.outlineFocusId
                        LaunchedEffect(focusId, rows) {
                            if (focusId == null) return@LaunchedEffect
                            val index = rows.indexOfFirst { it.key == "step:$focusId" }
                            if (index >= 0) listState.scrollToItem(index)
                            if (draft.outlineFocusId == focusId) draft.outlineFocusId = null
                        }
                        // 拖动完成后在新行顺序生效后再恢复滚动位置，保持松手时的视口。
                        val scrollRestore = pendingScrollRestore
                        LaunchedEffect(scrollRestore, rows) {
                            if (scrollRestore != null) {
                                listState.scrollToItem(scrollRestore.first, scrollRestore.second)
                                pendingScrollRestore = null
                            }
                        }
                        // 拖到列表上下边缘时自动滚动，便于长流程跨容器移动。
                        LaunchedEffect(draggingId) {
                            val id = draggingId ?: return@LaunchedEffect
                            while (true) {
                                val info = listState.layoutInfo
                                val edge = 100f
                                val delta = when {
                                    dragPointerY < info.viewportStartOffset + edge -> -12f
                                    dragPointerY > info.viewportEndOffset - edge -> 12f
                                    else -> 0f
                                }
                                if (delta != 0f) {
                                    listState.scrollBy(delta)
                                    val doc = draft.document
                                    if (doc != null) {
                                        dropTarget = resolveFlowDropTarget(
                                            doc, rows, listState.layoutInfo, dragPointerY, id
                                        )
                                    }
                                }
                                delay(16)
                            }
                        }
                        if (!running && document != null && document.nodes.length() > 0) {
                            val activeTarget = dropTarget
                            Box(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 2.dp)
                                    .background(
                                        Color(if (draggingId != null) AppPalette.PRIMARY_CONTAINER else AppPalette.SURFACE_CONTAINER),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    if (draggingId != null) {
                                        "拖动中 · 松开放置到：${activeTarget?.label ?: "有效步骤或容器位置"}"
                                    } else {
                                        "长按步骤图标拖动排序，可跨容器拖入；点「⋮」打开操作菜单"
                                    },
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    fontWeight = if (draggingId != null) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (draggingId != null) Color(AppPalette.PRIMARY)
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().onGloballyPositioned { listTop = it.positionInRoot().y },
                            contentPadding = PaddingValues(start = 15.dp, end = 15.dp, top = 4.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (document != null && document.nodes.length() == 0) {
                                item("empty") {
                                    EmptyState(
                                        title = "流程还是空的",
                                        description = "从添加步骤开始，把点击、找图和条件按顺序排好。",
                                        icon = R.drawable.ic_flow,
                                        action = "添加第一个步骤",
                                        onClick = {
                                            draft.insertTarget = FlowInsertTarget(null, "children", 0, "主流程开头")
                                        }
                                    )
                                }
                            } else {
                                items(rows, key = { it.key }) { row ->
                                    when (row) {
                                        is OutlineRow.Step -> {
                                            val id = row.flat.node.optString("id")
                                            val activeTarget = dropTarget
                                            val dropEdge = activeTarget
                                                ?.takeIf { it.rowKey == row.key && it.indicator != FlowDropIndicator.INSERT }
                                                ?.indicator
                                            val dragEnabled = !running && document != null
                                            FlowStepRow(
                                                flat = row.flat,
                                                running = running,
                                                documentAvailable = true,
                                                dragEnabled = dragEnabled,
                                                isDragging = draggingId == id,
                                                dropEdge = dropEdge,
                                                onDragStart = { iconTop, localY ->
                                                    val doc = draft.document
                                                    if (doc != null && draggingId == null) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        draggingId = id
                                                        dragPointerY = iconTop - listTop + localY
                                                        dropTarget = resolveFlowDropTarget(
                                                            doc, rows, listState.layoutInfo, dragPointerY, id
                                                        )
                                                    }
                                                },
                                                onDrag = { deltaY ->
                                                    if (draggingId == id) {
                                                        dragPointerY += deltaY
                                                        val doc = draft.document
                                                        if (doc != null) {
                                                            dropTarget = resolveFlowDropTarget(
                                                                doc, rows, listState.layoutInfo, dragPointerY, id
                                                            )
                                                        }
                                                    }
                                                },
                                                onDragEnd = {
                                                    if (draggingId == id) {
                                                        val target = dropTarget
                                                        draggingId = null
                                                        dropTarget = null
                                                        if (target != null) {
                                                            val savedIndex = listState.firstVisibleItemIndex
                                                            val savedOffset = listState.firstVisibleItemScrollOffset
                                                            if (mutate {
                                                                    it.moveTo(id, target.parentId, target.slot, target.index)
                                                                }
                                                            ) {
                                                                expandPath(target.parentId)
                                                                // 在新行顺序生效后恢复松手时的滚动位置。
                                                                pendingScrollRestore = savedIndex to savedOffset
                                                                toast("已移动步骤")
                                                            }
                                                        }
                                                    }
                                                },
                                                onDragCancel = {
                                                    if (draggingId == id) {
                                                        draggingId = null
                                                        dropTarget = null
                                                    }
                                                }
                                            )
                                        }
                                        is OutlineRow.Branch -> FlowBranchLabel(row.label, row.depth)
                                        is OutlineRow.Insert -> {
                                            val activeTarget = dropTarget
                                            val isDropTarget = activeTarget?.let {
                                                it.rowKey == row.key && it.indicator == FlowDropIndicator.INSERT
                                            } == true
                                            FlowInsertRow(row.target, row.depth, running, isDropTarget)
                                        }
                                        is OutlineRow.AddSwitchCase -> {
                                            val activeTarget = dropTarget
                                            val isDropTarget = activeTarget?.let {
                                                it.rowKey == row.key && it.indicator == FlowDropIndicator.INSERT
                                            } == true
                                            FlowAddSwitchCaseRow(row.switchId, row.caseCount, row.depth, running, isDropTarget)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        draft.insertTarget?.let { target -> ModuleLibrarySheet(target, running) }
        draft.actionId?.let { id -> NodeActionSheet(id, running) }
        draft.moveId?.let { id -> MoveNodeSheet(id, running) }
        draft.convertId?.let { id -> ConvertImageNodeSheet(id, running) }
        draft.deleteId?.let { id -> DeleteNodeDialog(id, running) }
        draft.imageTarget?.let { target -> ImagePickerSheet(target, running) }
        draft.templateSaveNodeId?.let { nodeId -> TemplateSaveSheet(nodeId) }
        if (draft.showLeaveDialog) {
            ConfirmActionSheet(
                title = "还有未保存的修改",
                message = "离开后，本次对流程的修改将不会保存。",
                confirmLabel = "放弃修改并离开",
                onDismiss = { draft.showLeaveDialog = false },
                danger = true,
                cancelLabel = "继续编辑",
                onConfirm = {
                    draft.showLeaveDialog = false
                    draft.dirty = false
                    finish()
                }
            )
        }
    }

    @Composable
    private fun FlowLoadError(message: String) {
        Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            IconTileLocal(R.drawable.ic_flow, warning = true)
            Text("无法打开流程", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp))
            Text(message, fontSize = 13.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 18.dp))
            SecondaryAction("返回任务详情") { finish() }
        }
    }

    @Composable
    private fun FlowStepRow(
        flat: FlowDocument.FlatNode,
        running: Boolean,
        documentAvailable: Boolean,
        dragEnabled: Boolean = false,
        isDragging: Boolean = false,
        dropEdge: FlowDropIndicator? = null,
        onDragStart: (Float, Float) -> Unit = { _, _ -> },
        onDrag: (Float) -> Unit = {},
        onDragEnd: () -> Unit = {},
        onDragCancel: () -> Unit = {}
    ) {
        val node = flat.node
        val id = node.optString("id")
        val type = node.optString("type")
        val enabled = node.optBoolean("enabled", true)
        val container = type in setOf("sequence", "repeat", "condition", "onError", "imageSwitch")
        val supported = FlowModuleCatalog.supported(type)
        val title = stepTitle(node)
        val summary = FlowModuleCatalog.summary(node)
        val childCount = countChildren(node)
        // 只有存在子步骤的容器才显示折叠按钮，避免空容器把唯一入口藏起来。
        val canFold = isFoldable(type) && childCount > 0
        val collapsed = canFold && id in draft.collapsedIds
        val summaryText = if (collapsed) "已折叠 $childCount 个步骤" else summary
        val guideColor = Color(AppPalette.OUTLINE_VARIANT)
        val dropColor = Color(AppPalette.PRIMARY)
        var iconTop by remember(id) { mutableFloatStateOf(0f) }
        val latestDragStart by rememberUpdatedState(onDragStart)
        val latestDrag by rememberUpdatedState(onDrag)
        val latestDragEnd by rememberUpdatedState(onDragEnd)
        val latestDragCancel by rememberUpdatedState(onDragCancel)
        Row(
            Modifier.fillMaxWidth()
                .drawBehind {
                    // 子步骤左侧的虚线引导线，对应设计稿的容器缩进。
                    if (flat.depth > 0) {
                        val x = (flat.depth * 14).dp.toPx() + 4.dp.toPx()
                        drawLine(
                            guideColor, Offset(x, 0f), Offset(x, size.height),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                        )
                    }
                    // 拖拽经过步骤行时，在行的上方或下方画出插入位置线。
                    val stroke = 3.dp.toPx()
                    when (dropEdge) {
                        FlowDropIndicator.BEFORE -> drawLine(
                            dropColor, Offset(0f, stroke / 2), Offset(size.width, stroke / 2), strokeWidth = stroke
                        )
                        FlowDropIndicator.AFTER -> drawLine(
                            dropColor, Offset(0f, size.height - stroke / 2),
                            Offset(size.width, size.height - stroke / 2), strokeWidth = stroke
                        )
                        else -> Unit
                    }
                }
                .padding(start = (flat.depth * 14).dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 顶层显示序号，子步骤显示缩进圆点。
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                if (flat.depth == 0) {
                    Box(Modifier.size(22.dp).background(Color(AppPalette.SURFACE_CONTAINER), CircleShape),
                        contentAlignment = Alignment.Center) {
                        Text("${flat.number}", fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Box(Modifier.size(6.dp).background(Color(AppPalette.OUTLINE), CircleShape))
                }
            }
            Surface(
                modifier = Modifier.weight(1f),
                color = when {
                    isDragging -> MaterialTheme.colorScheme.secondaryContainer
                    container -> Color(AppPalette.SURFACE_CONTAINER_LOW)
                    else -> MaterialTheme.colorScheme.surface
                },
                shadowElevation = if (isDragging) 6.dp else 0.dp,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    if (isDragging) 1.5.dp else 1.dp,
                    if (isDragging) dropColor else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Row(
                    Modifier.padding(horizontal = 9.dp, vertical = 8.dp).alpha(if (enabled) 1f else .56f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 长按图标拖动排序；普通点击仍进入步骤参数页。
                    Box(
                        Modifier.size(36.dp)
                            .semantics {
                                contentDescription = if (dragEnabled) "长按拖动步骤「$title」" else "步骤图标「$title」"
                            }
                            .onGloballyPositioned { iconTop = it.positionInRoot().y }
                            .pointerInput(id, dragEnabled) {
                                if (dragEnabled) detectDragGesturesAfterLongPress(
                                    onDragStart = { offset -> latestDragStart(iconTop, offset.y) },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        latestDrag(amount.y)
                                    },
                                    onDragEnd = { latestDragEnd() },
                                    onDragCancel = { latestDragCancel() }
                                )
                            }
                            .clickable(enabled = !isDragging) { draft.editingId = id },
                        contentAlignment = Alignment.Center
                    ) {
                        FlowIconTile(type, warning = !supported, small = true)
                    }
                    Column(
                        Modifier.weight(1f).clickable { draft.editingId = id }.padding(horizontal = 9.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                title,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (!supported) {
                                Text(
                                    "只读",
                                    fontSize = 12.sp,
                                    lineHeight = 14.sp,
                                    color = Color(AppPalette.TERTIARY),
                                    modifier = Modifier.padding(start = 6.dp)
                                        .background(Color(AppPalette.TERTIARY_CONTAINER), RoundedCornerShape(50))
                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(
                            summaryText,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    if (canFold) {
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                                .clickable { toggleCollapsed(id) },
                            contentAlignment = Alignment.Center
                        ) {
                            AppIcon(
                                R.drawable.ic_arrow,
                                if (collapsed) "展开子步骤" else "收起子步骤",
                                Modifier.size(14.dp).rotate(if (collapsed) 0f else 90f)
                            )
                        }
                    }
                    FlowSwitch(checked = enabled, enabled = !running) { value ->
                        mutate { document -> document.setEnabled(id, value) }
                    }
                    Box(
                        Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                            .clickable { draft.actionId = id },
                        contentAlignment = Alignment.Center
                    ) {
                        AppIcon(R.drawable.ic_more, "步骤操作", Modifier.size(17.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun FlowBranchLabel(label: String, depth: Int) {
        val warm = label == "如果"
        val bg = if (warm) Color(AppPalette.TERTIARY_CONTAINER) else Color(AppPalette.SURFACE_CONTAINER)
        val fg = if (warm) Color(AppPalette.TERTIARY) else MaterialTheme.colorScheme.onSurfaceVariant
        Row(
            Modifier.fillMaxWidth().padding(start = (depth * 14 + 26).dp, top = 2.dp, bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(color = bg, shape = RoundedCornerShape(50)) {
                Text(
                    label,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                )
            }
        }
    }

    @Composable
    private fun FlowInsertRow(
        target: FlowInsertTarget,
        depth: Int,
        running: Boolean,
        isDropTarget: Boolean = false
    ) {
        val outline = if (isDropTarget) Color(AppPalette.PRIMARY) else Color(AppPalette.PRIMARY).copy(alpha = 0.42f)
        val background = if (isDropTarget) Color(AppPalette.PRIMARY_CONTAINER) else Color(AppPalette.PRIMARY_CONTAINER).copy(alpha = 0.55f)
        Row(Modifier.fillMaxWidth().padding(start = (depth * 14 + 26).dp)) {
            Row(
                Modifier.weight(1f).heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(background, RoundedCornerShape(12.dp))
                    .drawBehind {
                        drawRoundRect(
                            color = outline,
                            cornerRadius = CornerRadius(12.dp.toPx()),
                            style = Stroke(
                                width = if (isDropTarget) 2.dp.toPx() else 1.5.dp.toPx(),
                                pathEffect = if (isDropTarget) null
                                else PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                            )
                        )
                    }
                    .clickable(enabled = !running) { draft.insertTarget = target }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompositionLocalProvider(LocalContentColor provides Color(AppPalette.PRIMARY)) {
                    AppIcon(R.drawable.ic_add, modifier = Modifier.size(15.dp))
                }
                Text(
                    if (target.parentId == null) "添加步骤" else "添加步骤 · ${target.label}",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(AppPalette.PRIMARY),
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    @Composable
    private fun FlowAddSwitchCaseRow(
        switchId: String,
        caseCount: Int,
        depth: Int,
        running: Boolean,
        isDropTarget: Boolean = false
    ) {
        val canAdd = !running && caseCount < 20
        val outline = if (isDropTarget) Color(AppPalette.PRIMARY) else Color(AppPalette.PRIMARY).copy(alpha = 0.42f)
        val background = if (isDropTarget) Color(AppPalette.PRIMARY_CONTAINER) else Color(AppPalette.PRIMARY_CONTAINER).copy(alpha = 0.55f)
        val fg = if (caseCount >= 20) MaterialTheme.colorScheme.onSurfaceVariant else Color(AppPalette.PRIMARY)
        Row(Modifier.fillMaxWidth().padding(start = (depth * 14 + 26).dp)) {
            Row(
                Modifier.weight(1f).heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(background, RoundedCornerShape(12.dp))
                    .drawBehind {
                        drawRoundRect(
                            color = outline,
                            cornerRadius = CornerRadius(12.dp.toPx()),
                            style = Stroke(
                                width = if (isDropTarget) 2.dp.toPx() else 1.5.dp.toPx(),
                                pathEffect = if (isDropTarget) null
                                else PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                            )
                        )
                    }
                    .alpha(if (caseCount >= 20) .55f else 1f)
                    .clickable(enabled = canAdd) { addSwitchCase(switchId) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompositionLocalProvider(LocalContentColor provides fg) {
                    AppIcon(R.drawable.ic_add, modifier = Modifier.size(15.dp))
                }
                Text(
                    if (caseCount >= 20) "命中分支已达上限（20）" else "添加命中分支",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ModuleLibrarySheet(target: FlowInsertTarget, running: Boolean) {
        val document = draft.document ?: return
        val definitions = FlowModuleCatalog.all.filter { it.category == draft.libraryCategory }
        var libraryTab by remember { mutableStateOf(FlowLibraryTab.MODULES) }
        var deletingSnippet by remember { mutableStateOf<FlowSnippets.Info?>(null) }
        var snippetDeleteBusy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        // 切到模板或片段页时再读取本机数据，避免打开模块库就做磁盘读取。
        LaunchedEffect(libraryTab) {
            when (libraryTab) {
                FlowLibraryTab.TEMPLATES -> loadTemplates()
                FlowLibraryTab.SNIPPETS -> loadSnippets()
                FlowLibraryTab.MODULES -> Unit
            }
        }
        ModalBottomSheet(
            onDismissRequest = { draft.insertTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            dragHandle = { AppSheetDragHandle() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("添加步骤", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "插入到 · ${target.label}",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Box(
                        Modifier.size(32.dp)
                            .clip(CircleShape)
                            .background(Color(AppPalette.SURFACE_CONTAINER))
                            .clickable { draft.insertTarget = null },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", fontSize = 13.sp, color = Color(AppPalette.ON_SURFACE_VARIANT))
                    }
                }
                Spacer(Modifier.height(12.dp))
                SegmentedTabs(
                    options = listOf("基础模块", "常用模板", "代码片段"),
                    selectedIndex = libraryTab.ordinal
                ) { index ->
                    libraryTab = FlowLibraryTab.entries[index]
                }
                if (libraryTab == FlowLibraryTab.MODULES) {
                    Box(Modifier.padding(top = 10.dp)) {
                        WrapChoiceGroup(
                            options = FlowModuleCatalog.Category.entries.map { it.name to it.label },
                            selected = draft.libraryCategory.name,
                            onSelect = { name ->
                                draft.libraryCategory = FlowModuleCatalog.Category.valueOf(name)
                            }
                        )
                    }
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (libraryTab) {
                        FlowLibraryTab.SNIPPETS -> when {
                            draft.snippetsLoading -> Row(
                                Modifier.fillMaxWidth().padding(vertical = 22.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp,
                                    color = Color(AppPalette.PRIMARY))
                                Text("正在读取代码片段…", fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp))
                            }
                            draft.snippetsError != null -> Column(
                                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(draft.snippetsError.orEmpty(), fontSize = 12.sp, lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                CompactActionPill("重试", onClick = { scope.launch { loadSnippets() } }, tone = PillTone.SOFT)
                            }
                            draft.snippets.isEmpty() -> InfoNotice(
                                "暂无代码片段。录制完成后保存为代码片段，即可在这里插入到当前流程。",
                                compact = true
                            )
                            else -> draft.snippets.chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    pair.forEach { info ->
                                        SnippetCard(info, running, Modifier.weight(1f),
                                            onDelete = { deletingSnippet = info }) {
                                            insertSnippet(target, info)
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        FlowLibraryTab.TEMPLATES -> {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${draft.templates.size} 个模板 · 点击插入当前位置",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                CompactActionPill("管理模板", tone = PillTone.SOFT, onClick = {
                                    templateManagerLauncher.launch(Intent(this@FlowEditorActivity, TemplateManagerActivity::class.java))
                                })
                            }
                            when {
                                draft.templatesLoading -> Row(
                                    Modifier.fillMaxWidth().padding(vertical = 22.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp,
                                        color = Color(AppPalette.PRIMARY))
                                    Text("正在读取模板…", fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 8.dp))
                                }
                                draft.templatesError != null -> Column(
                                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(draft.templatesError.orEmpty(), fontSize = 12.sp, lineHeight = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    CompactActionPill("重试", onClick = { scope.launch { loadTemplates() } }, tone = PillTone.SOFT)
                                }
                                draft.templates.isEmpty() -> InfoNotice(
                                    "暂无常用模板。在任务步骤操作里选择「保存为模板」，或点「管理模板」新建。",
                                    compact = true
                                )
                                else -> draft.templates.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { info ->
                                            TemplateCard(info, running, Modifier.weight(1f)) {
                                                insertTemplate(target, info)
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        FlowLibraryTab.MODULES -> definitions.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { definition ->
                                    val allowed = document.canInsert(definition.type, target.parentId, target.slot)
                                    ModuleCard(definition, allowed, running, Modifier.weight(1f)) {
                                        addModule(target, definition)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                InfoNotice(
                    "锚点、异常兜底只能放在主流程顶层；退出循环和进入下一轮只能放在循环内。代码片段按顺序组包裹插入，常用模板按原结构插入。",
                    compact = true
                )
                Spacer(Modifier.height(12.dp))
            }
        }
        deletingSnippet?.let { info ->
            ConfirmActionSheet(
                title = "删除代码片段",
                message = "确定删除「${info.name}」？已插入任务中的步骤会保留。此操作无法撤销。",
                confirmLabel = if (snippetDeleteBusy) "正在删除…" else "删除",
                onDismiss = { if (!snippetDeleteBusy) deletingSnippet = null },
                danger = true,
                busy = snippetDeleteBusy,
                onConfirm = {
                    if (snippetDeleteBusy) return@ConfirmActionSheet
                    snippetDeleteBusy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { FlowSnippets.delete(this@FlowEditorActivity, info.id, info.revision) }
                        }
                        snippetDeleteBusy = false
                        deletingSnippet = null
                        result.onSuccess { toast("已删除代码片段「${info.name}」") }
                            .onFailure { toast(it.message ?: "删除代码片段失败", long = true) }
                        loadSnippets()
                    }
                }
            )
        }
    }

    @Composable
    private fun ModuleCard(
        definition: FlowModuleCatalog.Definition,
        enabled: Boolean,
        running: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        Surface(
            modifier = modifier.alpha(if (enabled) 1f else .45f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = enabled && !running, onClick = onClick),
            color = Color(AppPalette.SURFACE_CONTAINER_LOW),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
                FlowIconTile(definition.type, small = true)
                Column(Modifier.padding(start = 9.dp)) {
                    Text(
                        definition.label,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        definition.description,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun SnippetCard(
        info: FlowSnippets.Info,
        running: Boolean,
        modifier: Modifier = Modifier,
        onDelete: () -> Unit,
        onClick: () -> Unit
    ) {
        Surface(
            modifier = modifier.alpha(if (info.nodeCount > 0) 1f else .45f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = info.nodeCount > 0 && !running, onClick = onClick),
            color = Color(AppPalette.SURFACE_CONTAINER_LOW),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                FlowIconTile("gesture", small = true)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        info.name,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        info.description.ifBlank { "${info.nodeCount} 个步骤" },
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                // 右上角小删除图标，避免文字按钮抢占卡片内容宽度。
                Box(
                    modifier = Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onDelete),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.ic_temp_trash),
                        contentDescription = "删除代码片段",
                        tint = Color(AppPalette.ERROR),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun TemplateCard(
        info: FlowTemplates.Info,
        running: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        Surface(
            modifier = modifier.alpha(if (info.nodeCount > 0) 1f else .45f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = info.nodeCount > 0 && !running, onClick = onClick),
            color = Color(AppPalette.SURFACE_CONTAINER_LOW),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
                FlowIconTile("sequence", small = true)
                Column(Modifier.weight(1f).padding(start = 9.dp)) {
                    Text(
                        info.name,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        info.description.ifBlank {
                            if (info.nodeCount > 0) "${info.nodeCount} 个步骤" else "空模板，请在模板管理中编辑"
                        },
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }

    private fun addModule(target: FlowInsertTarget, definition: FlowModuleCatalog.Definition) {
        var newId: String? = null
        val added = mutate { document ->
            val node = FlowModuleCatalog.create(definition)
            if (definition.type == "anchor") {
                FlowModuleCatalog.editableProps(node).put("name", document.uniqueAnchorName())
            }
            document.insert(target.parentId, target.slot, target.index, node)
            newId = node.optString("id")
        }
        if (added) {
            draft.insertTarget = null
            // 插入到折叠容器时自动展开，返回大纲后能直接看到新步骤。
            expandPath(target.parentId)
            newId?.let {
                draft.editingId = it
                // 返回大纲后滚动到刚插入的步骤，而不是回到列表顶部。
                draft.outlineFocusId = it
            }
        }
    }

    @Composable
    private fun NodeActionSheet(id: String, running: Boolean) {
        val document = draft.document ?: return
        val location = document.find(id) ?: return
        val node = location.node
        val type = node.optString("type")
        val canMoveUp = location.index > 0
        val canMoveDown = location.index < document.list(location.parentId, location.slot).length() - 1
        ActionSheet(title = "步骤操作", onDismiss = { draft.actionId = null }) {
            SectionCard {
                FlowActionRow("上移", R.drawable.ic_arrow, enabled = canMoveUp && !running, rotation = -90f) {
                    if (mutate { it.move(id, -1) }) draft.actionId = null
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FlowActionRow("下移", R.drawable.ic_arrow, enabled = canMoveDown && !running, rotation = 90f) {
                    if (mutate { it.move(id, 1) }) draft.actionId = null
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DesignRow("复制步骤", "", R.drawable.ic_edit, enabled = !running && canDuplicateNode(document, id), compact = true) {
                    val copy = document.duplicate(id)
                    if (copy != null) {
                        draft.dirty = true
                        draft.version++
                        draft.actionId = null
                        val copyId = copy.node.optString("id")
                        draft.editingId = copyId
                        // 复制后定位到副本，返回大纲时不会跳回顶部。
                        draft.outlineFocusId = copyId
                    }
                }
                if (type != "switchCase") {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DesignRow("移动到容器", "", R.drawable.ic_folder, enabled = !running, compact = true) {
                        draft.actionId = null
                        draft.moveId = id
                    }
                    if (FlowModuleCatalog.isConvertibleImageType(type)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DesignRow("转换组件类型", "", R.drawable.ic_switch_lists, enabled = !running, compact = true) {
                            draft.actionId = null
                            draft.convertId = id
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DesignRow("保存为常用模板", "", R.drawable.ic_book, enabled = !running, compact = true) {
                        draft.actionId = null
                        draft.templateSaveError = null
                        draft.templateSaveNodeId = id
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val canDelete = canDeleteNode(document, id)
                DesignRow(
                    title = if (type == "switchCase") "删除命中分支" else "删除步骤",
                    description = "",
                    icon = R.drawable.ic_temp_trash,
                    enabled = !running && canDelete,
                    compact = true,
                    danger = true
                ) {
                    draft.actionId = null
                    draft.deleteId = id
                }
            }
        }
    }

    @Composable
    private fun FlowActionRow(
        label: String, icon: Int, enabled: Boolean, danger: Boolean = false,
        rotation: Float = 0f, onClick: () -> Unit
    ) {
        val iconBg = if (danger) AppPalette.ERROR_CONTAINER else AppPalette.SURFACE_CONTAINER
        val iconFg = if (danger) AppPalette.ERROR else AppPalette.ON_SURFACE_VARIANT
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .heightIn(min = 56.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(color = Color(iconBg), contentColor = Color(iconFg), shape = RoundedCornerShape(10.dp)) {
                Box(Modifier.size(36.dp).rotate(rotation), contentAlignment = Alignment.Center) {
                    AppIcon(icon, modifier = Modifier.size(18.dp))
                }
            }
            Text(
                label,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 12.dp),
                color = if (danger) Color(AppPalette.ERROR) else MaterialTheme.colorScheme.onSurface.copy(
                    alpha = if (enabled) 1f else .45f
                )
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun MoveNodeSheet(id: String, running: Boolean) {
        val document = draft.document ?: return
        val targets = remember(draft.version, id) {
            document.containerTargets(id).filter { document.canMoveTo(id, it.parentId, it.slot) }
        }
        ModalBottomSheet(
            onDismissRequest = { draft.moveId = null },
            containerColor = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            dragHandle = { AppSheetDragHandle() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp)) {
                Text("移动到容器", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                Text(
                    "步骤会插入到所选容器的开头或末尾，可再返回大纲调整顺序。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp, bottom = 12.dp)
                )
                Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                    SectionCard {
                        targets.forEachIndexed { index, target ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DesignRow(target.label, "", R.drawable.ic_folder, enabled = !running, compact = true) {
                                val moved = mutate { doc ->
                                    doc.moveTo(id, target.parentId, target.slot, target.index)
                                }
                                if (moved) {
                                    // 移动到折叠容器后展开目标路径，避免步骤看不见。
                                    expandPath(target.parentId)
                                    draft.moveId = null
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ConvertImageNodeSheet(id: String, running: Boolean) {
        val document = draft.document ?: return
        val node = document.find(id)?.node ?: return
        val type = node.optString("type")
        val targets = remember(type) {
            FlowModuleCatalog.convertibleImageDefinitions().filter { it.type != type }
        }
        val hasMultipleImages = type == "multiImage" &&
            (FlowModuleCatalog.properties(node).optJSONArray("images")?.length() ?: 0) > 1
        ModalBottomSheet(
            onDismissRequest = { draft.convertId = null },
            containerColor = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            dragHandle = { AppSheetDragHandle() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp)) {
                Text("转换组件类型", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                Text(
                    "当前：${FlowModuleCatalog.displayName(node)} · 自动保留图片、阈值、区域等通用参数" +
                        if (hasMultipleImages) "；转为单图组件时保留第 1 张有效图片" else "",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp, bottom = 12.dp)
                )
                Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                    SectionCard {
                        targets.forEachIndexed { index, def ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !running) {
                                        if (convertImageNode(id, def.type)) draft.convertId = null
                                    }
                                    .heightIn(min = 58.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FlowIconTile(def.type, small = true)
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(
                                        def.label,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (running) .45f else 1f)
                                    )
                                    Text(
                                        def.description,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    @Composable
    internal fun DeleteNodeDialog(id: String, running: Boolean) {
        val document = draft.document ?: return
        val node = document.find(id)?.node ?: return
        val title = stepTitle(node)
        val childCount = countChildren(node)
        val hasChildren = childCount > 0
        ConfirmActionSheet(
            title = "删除步骤",
            message = "确定删除「$title」？" + if (hasChildren) "容器内的 $childCount 个步骤也会一并删除。" else "此操作无法撤销。",
            confirmLabel = "删除",
            onDismiss = { draft.deleteId = null },
            onConfirm = {
                if (canDeleteNode(document, id) && mutate { it.remove(id) }) {
                    // 删除后清理已不存在的折叠记录，避免 ID 集合越积越多。
                    draft.collapsedIds = draft.collapsedIds
                        .filter { collapsedId -> draft.document?.find(collapsedId) != null }
                        .toSet()
                    draft.deleteId = null
                    if (draft.editingId == id) draft.editingId = null
                }
            },
            danger = true,
            enabled = !running
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    internal fun ImagePickerSheet(target: FlowImageTarget, running: Boolean) {
        var query by remember { mutableStateOf("") }
        // null 表示当前任务；其他值表示从对应任务的素材中选取，选用后会复制到当前任务。
        var sourceTask by remember { mutableStateOf<String?>(null) }
        var sourceTasks by remember { mutableStateOf(emptyList<String>()) }
        var sourceAssets by remember { mutableStateOf(emptyList<TaskManager.ImageInfo>()) }
        var sourceLoading by remember { mutableStateOf(false) }
        var sourceError by remember { mutableStateOf<String?>(null) }
        var copying by remember { mutableStateOf(false) }
        var sourceExpanded by remember { mutableStateOf(false) }
        val selected = imageValue(target)
        val currentLabel = if (templateId != null) "当前模板" else "当前任务"
        // 固定素材列表高度，切换来源任务或切换加载状态时弹窗整体高度保持不变。
        val listHeight = (LocalConfiguration.current.screenHeightDp * 0.34f).dp.coerceIn(200.dp, 320.dp)
        val currentSource = sourceTask
        val available = if (currentSource == null) draft.assets else sourceAssets
        val filtered = available.filter { query.isBlank() || it.file.name.contains(query, ignoreCase = true) }
        // 打开素材选择时读取可用的其他任务名称，排除当前任务自身。
        LaunchedEffect(Unit) {
            sourceTasks = withContext(Dispatchers.IO) {
                try {
                    TaskManager.listTasks(this@FlowEditorActivity).map { it.name }.filter { it != taskName }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
        // 切换到其他任务时按需读取该任务的素材列表。
        LaunchedEffect(currentSource) {
            if (currentSource == null) return@LaunchedEffect
            sourceLoading = true
            sourceError = null
            sourceAssets = emptyList()
            try {
                sourceAssets = withContext(Dispatchers.IO) {
                    check(TaskManager.listTasks(this@FlowEditorActivity).any { it.name == currentSource }) { "来源任务不存在" }
                    TaskManager.imageInfos(this@FlowEditorActivity, currentSource)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                sourceError = error.message ?: "读取其他任务素材失败"
            } finally {
                if (sourceTask == currentSource) sourceLoading = false
            }
        }
        ModalBottomSheet(
            onDismissRequest = { draft.imageTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            dragHandle = { AppSheetDragHandle() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("选择图片素材", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (currentSource == null) "$currentLabel · images/ · ${draft.assets.size} 张"
                            else "来自任务「$currentSource」· ${sourceAssets.size} 张 · 选择后复制到$currentLabel",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Box(
                        Modifier.size(32.dp)
                            .clip(CircleShape)
                            .background(Color(AppPalette.SURFACE_CONTAINER))
                            .clickable { draft.imageTarget = null },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", fontSize = 13.sp, color = Color(AppPalette.ON_SURFACE_VARIANT))
                    }
                }
                // 任务较多时使用下拉选择素材来源，避免横向排列拥挤。
                if (sourceTasks.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text("素材来源", fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            // 下拉菜单与选择框等宽，任务多时在菜单内滚动。
                            val fieldWidth = maxWidth
                            Surface(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(enabled = !running && !copying) { sourceExpanded = true },
                                color = MaterialTheme.colorScheme.background,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 42.dp)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (currentSource == null) currentLabel else currentSource,
                                        fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    AppIcon(R.drawable.ic_arrow, "切换素材来源",
                                        Modifier.padding(start = 8.dp).size(13.dp)
                                            .rotate(if (sourceExpanded) 270f else 90f))
                                }
                            }
                            DropdownMenu(
                                expanded = sourceExpanded,
                                onDismissRequest = { sourceExpanded = false },
                                modifier = Modifier.width(fieldWidth).heightIn(max = 320.dp)
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            currentLabel, fontSize = 14.sp,
                                            fontWeight = if (currentSource == null) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (currentSource == null) Color(AppPalette.PRIMARY)
                                            else MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    onClick = { sourceTask = null; query = ""; sourceExpanded = false },
                                    trailingIcon = if (currentSource == null) {
                                        { Text("✓", fontSize = 14.sp, color = Color(AppPalette.PRIMARY)) }
                                    } else null
                                )
                                sourceTasks.forEach { name ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                name, fontSize = 14.sp,
                                                fontWeight = if (currentSource == name) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (currentSource == name) Color(AppPalette.PRIMARY)
                                                else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        onClick = { sourceTask = name; query = ""; sourceExpanded = false },
                                        trailingIcon = if (currentSource == name) {
                                            { Text("✓", fontSize = 14.sp, color = Color(AppPalette.PRIMARY)) }
                                        } else null
                                    )
                                }
                            }
                        }
                    }
                }
                DesignField(
                    "搜索素材名称",
                    query,
                    { query = it },
                    modifier = Modifier.padding(top = 10.dp),
                    compact = true,
                    placeholder = "输入文件名筛选…"
                )
                Column(Modifier.fillMaxWidth().height(listHeight).verticalScroll(rememberScrollState())
                    .padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        currentSource != null && sourceLoading -> Row(
                            Modifier.fillMaxWidth().padding(vertical = 22.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp,
                                color = Color(AppPalette.PRIMARY))
                            Text("正在读取素材…", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 8.dp))
                        }
                        currentSource != null && sourceError != null -> Text(sourceError.orEmpty(),
                            fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
                        else -> {
                            filtered.chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    pair.forEach { info ->
                                        val active = currentSource == null &&
                                            selected.removePrefix("images/") == info.file.name
                                        Surface(
                                            modifier = Modifier.weight(1f)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable(enabled = !running && !copying) {
                                                    if (currentSource == null) {
                                                        setImage(target, info.file.name)
                                                        draft.imageTarget = null
                                                    } else if (!copying) {
                                                        // 其他任务素材：先复制到当前任务或模板，再把实际文件名写入节点。
                                                        copying = true
                                                        val origin = currentSource
                                                        val expectedRevision = draft.templateRevision
                                                        lifecycleScope.launch {
                                                            val copied = try {
                                                                withContext(Dispatchers.IO) {
                                                                    TaskManager.copyImage(
                                                                        info.file,
                                                                        TaskManager.imagesDir(this@FlowEditorActivity, resourceName)
                                                                    )
                                                                }
                                                            } catch (error: CancellationException) {
                                                                throw error
                                                            } catch (error: Exception) {
                                                                copying = false
                                                                toast(error.message ?: "复制素材失败", long = true)
                                                                return@launch
                                                            }
                                                            val editingTemplate = templateId
                                                            if (editingTemplate != null) {
                                                                // 模板素材变更推进版本号，避免随后保存流程时冲突。
                                                                runCatching {
                                                                    withContext(Dispatchers.IO) {
                                                                        FlowTemplates.touch(
                                                                            this@FlowEditorActivity,
                                                                            editingTemplate,
                                                                            expectedRevision
                                                                        )
                                                                    }
                                                                }.onSuccess {
                                                                    draft.templateRevision = it.revision
                                                                    draft.templateName = it.name
                                                                }.onFailure {
                                                                    toast(it.message ?: "模板已被修改，请重新打开后再保存", long = true)
                                                                }
                                                            }
                                                            copying = false
                                                            refreshAssets()
                                                            if (draft.imageTarget != target) return@launch
                                                            setImage(target, copied.file.name)
                                                            draft.imageTarget = null
                                                            val message = when {
                                                                copied.reused -> "${currentLabel}已有相同素材，已选用 ${copied.file.name}"
                                                                copied.file.name == info.file.name ->
                                                                    "已从「$origin」复制素材 ${copied.file.name}"
                                                                else -> "已从「$origin」复制并另存为 ${copied.file.name}"
                                                            }
                                                            toast(message)
                                                        }
                                                    }
                                                },
                                            color = if (active) Color(AppPalette.PRIMARY_CONTAINER) else Color(AppPalette.SURFACE_CONTAINER_LOW),
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(
                                                if (active) 1.5.dp else 1.dp,
                                                if (active) Color(AppPalette.PRIMARY) else MaterialTheme.colorScheme.outlineVariant
                                            )
                                        ) {
                                            Column(Modifier.padding(8.dp)) {
                                                Box(Modifier.fillMaxWidth().height(72.dp)
                                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)),
                                                    contentAlignment = Alignment.Center) {
                                                    AssetThumbnail(info.file, info.file.lastModified(), info.sizeBytes,
                                                        Modifier.size(66.dp))
                                                }
                                                Text(
                                                    info.file.name,
                                                    fontSize = 12.sp,
                                                    lineHeight = 16.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(top = 6.dp)
                                                )
                                                Text(
                                                    "${info.dimensionText()} · ${info.sizeText()}",
                                                    fontSize = 12.sp,
                                                    lineHeight = 16.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            if (filtered.isEmpty()) {
                                Text(
                                    when {
                                        query.isNotBlank() -> "没有匹配的素材。"
                                        currentSource == null -> "${currentLabel}还没有素材，可以从相册导入第一张图片。"
                                        else -> "任务「$currentSource」还没有素材。"
                                    },
                                    fontSize = 12.sp, lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)
                                )
                            }
                        }
                    }
                }
                SecondaryAction(if (draft.importing || copying) "正在处理…" else "从相册导入",
                    enabled = !draft.importing && !copying && !running) {
                    launchImageImport()
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    internal fun stepTitle(node: JSONObject): String {
        val base = FlowModuleCatalog.displayName(node)
        val custom = node.optString("title").trim()
        return if (
            custom.isBlank() ||
            custom == base ||
            custom == node.optString("type") ||
            (node.optString("type") == "switchCase" && custom == "命中分支")
        ) base else "$base · $custom"
    }

    private fun countChildren(node: JSONObject): Int {
        var count = 0
        fun visit(array: JSONArray?) {
            if (array == null) return
            for (index in 0 until array.length()) {
                count++
                val child = array.optJSONObject(index) ?: continue
                listOf("children", "then", "else").forEach { visit(child.optJSONArray(it)) }
            }
        }
        listOf("children", "then", "else").forEach { visit(node.optJSONArray(it)) }
        return count
    }

    private sealed interface OutlineRow {
        val key: String

        data class Step(val flat: FlowDocument.FlatNode) : OutlineRow {
            override val key: String = "step:" + flat.node.optString("id")
        }

        data class Branch(
            override val key: String,
            val label: String,
            val depth: Int,
            val dropTarget: FlowInsertTarget
        ) : OutlineRow

        data class Insert(val target: FlowInsertTarget, val depth: Int) : OutlineRow {
            // 同一容器现在有开头和末尾两个入口，key 必须带上索引避免重复。
            override val key: String = "insert:${target.parentId}:${target.slot}:${target.index}"
        }

        data class AddSwitchCase(val switchId: String, val caseCount: Int, val depth: Int) : OutlineRow {
            override val key: String = "addCase:$switchId"
        }
    }

    /** 可折叠的容器类型；switchCase 也是带子步骤的分支，一并支持收起。 */
    private fun isFoldable(type: String): Boolean =
        type in setOf("sequence", "repeat", "condition", "onError", "imageSwitch", "switchCase")

    /**
     * 根据手指相对大纲列表的纵向位置解析拖动落点。
     * 步骤行按上下半区决定放到之前或之后，插入行和分支标题映射到对应容器位置；
     * 过滤非法目标（自身子树、类型限制）与无变化的落点。
     */
    private fun resolveFlowDropTarget(
        document: FlowDocument,
        rows: List<OutlineRow>,
        layoutInfo: LazyListLayoutInfo,
        pointerY: Float,
        draggingId: String
    ): FlowDropTarget? {
        val source = document.find(draggingId) ?: return null
        val visible = layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return null
        // 指针落在行间距时取最近的可见行，避免拖动目标闪烁消失。
        val item = visible.firstOrNull { pointerY >= it.offset && pointerY < it.offset + it.size }
            ?: visible.minByOrNull { info ->
                val top = info.offset
                val bottom = info.offset + info.size
                when {
                    pointerY < top -> top - pointerY
                    pointerY >= bottom -> pointerY - bottom
                    else -> 0f
                }
            } ?: return null
        val row = rows.firstOrNull { it.key == item.key } ?: return null
        val candidate = when (row) {
            is OutlineRow.Step -> {
                val flat = row.flat
                val before = pointerY < item.offset + item.size / 2f
                val index = if (before) flat.index else flat.index + 1
                FlowDropTarget(
                    flat.parentId, flat.slot, index,
                    "在「${stepTitle(flat.node)}」${if (before) "之前" else "之后"}",
                    row.key,
                    if (before) FlowDropIndicator.BEFORE else FlowDropIndicator.AFTER
                )
            }
            is OutlineRow.Insert -> FlowDropTarget(
                row.target.parentId, row.target.slot, row.target.index, row.target.label,
                row.key, FlowDropIndicator.INSERT
            )
            is OutlineRow.AddSwitchCase -> FlowDropTarget(
                row.switchId, "children", row.caseCount, "图片分支末尾",
                row.key, FlowDropIndicator.INSERT
            )
            is OutlineRow.Branch -> {
                val target = row.dropTarget
                FlowDropTarget(
                    target.parentId, target.slot, target.index, target.label,
                    "insert:${target.parentId}:${target.slot}:${target.index}",
                    FlowDropIndicator.INSERT
                )
            }
        }
        if (!document.canMoveTo(draggingId, candidate.parentId, candidate.slot)) return null
        val sameList = source.parentId == candidate.parentId && source.slot == candidate.slot
        if (sameList && (candidate.index == source.index || candidate.index == source.index + 1)) return null
        return candidate
    }

    /** 把树展开成大纲行；每个容器的开头和末尾都保留插入入口，折叠时隐藏内部行。 */
    private fun outlineRows(document: FlowDocument, collapsedIds: Set<String>): List<OutlineRow> {
        // 局部函数不能互相前向引用，这里用局部类承载递归遍历。
        class Builder {
            val rows = mutableListOf<OutlineRow>()

            fun step(node: JSONObject, parentId: String?, slot: String, index: Int, depth: Int) {
                rows += OutlineRow.Step(FlowDocument.FlatNode(node, parentId, slot, index, depth, index + 1, false))
            }

            // 递归遍历容器内容；空容器只留一条入口，避免“开头/末尾”重复。
            fun walkList(list: JSONArray, parentId: String?, slot: String, depth: Int, startLabel: String, endLabel: String) {
                if (list.length() == 0) {
                    rows += OutlineRow.Insert(FlowInsertTarget(parentId, slot, 0, startLabel), depth)
                    return
                }
                rows += OutlineRow.Insert(FlowInsertTarget(parentId, slot, 0, startLabel), depth)
                walk(list, parentId, slot, depth)
                rows += OutlineRow.Insert(FlowInsertTarget(parentId, slot, list.length(), endLabel), depth)
            }

            fun walk(list: JSONArray, parentId: String?, slot: String, depth: Int) {
                for (index in 0 until list.length()) {
                    val node = list.optJSONObject(index) ?: continue
                    val id = node.optString("id")
                    val type = node.optString("type")
                    step(node, parentId, slot, index, depth)
                    // 容器没有子步骤时不折叠，保证内部添加入口始终可达。
                    val collapsed = this@FlowEditorActivity.isFoldable(type) &&
                        id in collapsedIds && this@FlowEditorActivity.countChildren(node) > 0
                    if (collapsed) continue
                    when (type) {
                        "sequence", "repeat", "onError" -> {
                            val children = node.optJSONArray("children") ?: JSONArray()
                            val startLabel = when (type) {
                                "sequence" -> "顺序组开头"
                                "repeat" -> "循环体开头"
                                else -> "兜底步骤开头"
                            }
                            val endLabel = when (type) {
                                "sequence" -> "顺序组末尾"
                                "repeat" -> "循环体末尾"
                                else -> "兜底步骤末尾"
                            }
                            walkList(children, id, "children", depth + 1, startLabel, endLabel)
                        }
                        "condition" -> {
                            val thenNodes = node.optJSONArray("then") ?: JSONArray()
                            val elseNodes = node.optJSONArray("else") ?: JSONArray()
                            val thenStart = FlowInsertTarget(id, "then", 0, "「如果」分支开头")
                            rows += OutlineRow.Branch("branch:$id:then", "如果", depth + 1, thenStart)
                            walkList(thenNodes, id, "then", depth + 1, thenStart.label, "「如果」分支末尾")
                            val elseStart = FlowInsertTarget(id, "else", 0, "「否则」分支开头")
                            rows += OutlineRow.Branch("branch:$id:else", "否则", depth + 1, elseStart)
                            walkList(elseNodes, id, "else", depth + 1, elseStart.label, "「否则」分支末尾")
                        }
                        "imageSwitch" -> {
                            // 命中项本身是 switchCase，不能直接插入普通模块；进入每个命中分支后再提供入口。
                            val cases = node.optJSONArray("children") ?: JSONArray()
                            walk(cases, id, "children", depth + 1)
                            rows += OutlineRow.AddSwitchCase(id, cases.length(), depth + 1)
                            val fallback = node.optJSONArray("else") ?: JSONArray()
                            val elseStart = FlowInsertTarget(id, "else", 0, "「都不命中」分支开头")
                            rows += OutlineRow.Branch("branch:$id:else", "都不命中", depth + 1, elseStart)
                            walkList(fallback, id, "else", depth + 1, elseStart.label, "「都不命中」分支末尾")
                        }
                        "switchCase" -> {
                            val children = node.optJSONArray("children") ?: JSONArray()
                            walkList(children, id, "children", depth + 1, "「命中分支」开头", "「命中分支」末尾")
                        }
                    }
                }
            }
        }

        return Builder().apply {
            walkList(document.nodes, null, "children", 0, "主流程开头", "主流程末尾")
        }.rows
    }

    companion object {
        const val EXTRA_TASK = "task_name"
        const val EXTRA_TEMPLATE = "template_id"
    }
}

/** 模块图标映射；只做视觉分类，不参与流程语义。 */
internal fun flowIcon(type: String): Int = when (type) {
    "click", "repeatClick" -> R.drawable.ic_click
    "swipe", "gesture" -> R.drawable.ic_swipe
    "wait", "waitCondition", "waitImageAppear", "waitImageGone", "waitImageAppearGone", "waitClick", "waitStable", "waitEvent" -> R.drawable.ic_clock
    "log", "toastLog" -> R.drawable.ic_tool_log
    "sequence" -> R.drawable.ic_sequence
    "repeat" -> R.drawable.ic_loop
    "condition", "imageSwitch" -> R.drawable.ic_condition
    "image", "imageNearCenter", "imageStreak", "switchCase" -> R.drawable.ic_image
    "multiImage", "dialogClear" -> R.drawable.ic_multi
    "text" -> R.drawable.ic_text
    "anchor" -> R.drawable.ic_anchor
    "pause" -> R.drawable.ic_pause
    "onError" -> R.drawable.ic_stop
    "break", "continue", "endRound", "stop" -> R.drawable.ic_stop
    else -> R.drawable.ic_code
}

/** 按模块语义取色，与设计稿的蓝 / 绿 / 沙 / 红分组一致。 */
@Composable
internal fun FlowIconTile(type: String, warning: Boolean = false, small: Boolean = true) {
    val bg: Int
    val fg: Int
    when {
        warning -> { bg = AppPalette.ERROR_CONTAINER; fg = AppPalette.ERROR }
        type in setOf("sequence", "log", "toastLog") -> { bg = AppPalette.SECONDARY_CONTAINER; fg = AppPalette.SUCCESS }
        type in setOf("condition", "imageSwitch", "anchor", "pause") -> { bg = AppPalette.TERTIARY_CONTAINER; fg = AppPalette.TERTIARY }
        type in setOf("onError", "stop", "break", "continue", "endRound") -> {
            bg = AppPalette.ERROR_CONTAINER; fg = AppPalette.ERROR
        }
        else -> { bg = AppPalette.PRIMARY_CONTAINER; fg = AppPalette.PRIMARY }
    }
    Surface(
        color = Color(bg),
        contentColor = Color(fg),
        shape = RoundedCornerShape(if (small) 10.dp else 12.dp)
    ) {
        Box(Modifier.size(if (small) 34.dp else 42.dp), contentAlignment = Alignment.Center) {
            AppIcon(flowIcon(type), modifier = Modifier.size(if (small) 18.dp else 20.dp))
        }
    }
}

/** 流程步骤行与表单复用的紧凑开关，统一样式到 AppPillSwitch。 */
@Composable
internal fun FlowSwitch(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    AppPillSwitch(checked = checked, enabled = enabled, compact = true, onCheckedChange = onChange)
}

/** 参数页滑块：6dp 轨道 + 20dp 白底描边圆柄，触控高度 34dp。 */
@Composable
internal fun FlowSlider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    val start = 0.5f
    val end = 1f
    val fraction = ((value - start) / (end - start)).coerceIn(0f, 1f)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(34.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        val thumb = 20.dp
        val travel = (maxWidth - thumb).coerceAtLeast(0.dp)
        Box(
            Modifier.fillMaxWidth().height(6.dp)
                .background(Color(0xFFDCE4EE), RoundedCornerShape(99.dp))
        )
        if (fraction > 0f) {
            Box(
                Modifier.fillMaxWidth(fraction).height(6.dp)
                    .background(Color(AppPalette.PRIMARY), RoundedCornerShape(99.dp))
            )
        }
        Box(
            Modifier.offset(x = travel * fraction).size(thumb)
                .background(Color.White, CircleShape)
                .border(2.5.dp, Color(AppPalette.PRIMARY), CircleShape)
        )
        Box(
            Modifier.matchParentSize().pointerInput(Unit) {
                awaitEachGesture {
                    fun update(x: Float) {
                        val ratio = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onValueChange(start + ratio * (end - start))
                    }
                    val down = awaitFirstDown()
                    update(down.position.x)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        update(change.position.x)
                        change.consume()
                    }
                }
            }
        )
    }
}

/** 流程页统一的小图标底座。 */
@Composable
internal fun IconTileLocal(icon: Int, container: Boolean = false, warning: Boolean = false, small: Boolean = false) {
    val bg = when {
        warning -> AppPalette.ERROR_CONTAINER
        container -> AppPalette.SECONDARY_CONTAINER
        else -> AppPalette.PRIMARY_CONTAINER
    }
    val fg = when {
        warning -> AppPalette.ERROR
        container -> AppPalette.SUCCESS
        else -> AppPalette.PRIMARY
    }
    Surface(
        color = Color(bg),
        contentColor = Color(fg),
        shape = RoundedCornerShape(if (small) 10.dp else 12.dp)
    ) {
        Box(Modifier.size(if (small) 34.dp else 42.dp), contentAlignment = Alignment.Center) {
            AppIcon(icon, modifier = Modifier.size(if (small) 18.dp else 20.dp))
        }
    }
}
