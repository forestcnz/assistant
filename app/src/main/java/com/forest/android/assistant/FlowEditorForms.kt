package com.forest.android.assistant

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.flow.FlowModuleCatalog
import com.forest.android.assistant.ui.AppBackButton
import com.forest.android.assistant.ui.AppIcon
import com.forest.android.assistant.ui.AppPalette
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AssetThumbnail
import com.forest.android.assistant.ui.DesignField
import com.forest.android.assistant.ui.InfoNotice
import com.forest.android.assistant.ui.SectionCard
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** 参数页版本号：为子组件提供订阅点，避免 props 改变后被 Compose 跳过。 */
internal val LocalFlowVersion = compositionLocalOf { 0 }

/** 参数页：所有编辑立即写入内存中的 FlowDocument，返回大纲后统一保存。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlowEditorActivity.FlowParamsScreen() {
    val id = draft.editingId ?: return
    val document = draft.document ?: return
    val location = document.find(id)
    if (location == null) {
        LaunchedEffect(id) { draft.editingId = null }
        return
    }
    val node = location.node
    val runState by ScriptRunner.state.collectAsState()
    val running = runState.running
    // 读取版本号以订阅参数变化；字段值本身来自 node 的 props。
    @Suppress("UNUSED_VARIABLE")
    val version = draft.version
    BackHandler { draft.editingId = null }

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
                        AppBackButton(onClick = { draft.editingId = null }, modifier = Modifier.padding(start = 8.dp))
                    },
                    title = {
                        Column(Modifier.padding(start = 8.dp)) {
                            Text("步骤参数", fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
                            Text("$editorName · ${FlowModuleCatalog.displayName(node)}",
                                fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    actions = {
                        TextButton(onClick = { draft.editingId = null }) { Text("完成", fontWeight = FontWeight.Bold) }
                    }
                )
            }
        }
    ) { padding ->
        CompositionLocalProvider(LocalFlowVersion provides draft.version) {
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (running) {
                RunningReadOnlyCard(node, runState.paused)
            } else {
            ParamHeader(node, running)
            val type = node.optString("type")
            if (FlowModuleCatalog.isConvertibleImageType(type)) {
                ImageTypeConvertSection(node)
            }
            if (!FlowModuleCatalog.supported(type)) {
                UnsupportedModuleCard(node)
            } else {
                key(type) {
                when (type) {
                    "click" -> {
                        ParamSection("坐标与手势") {
                            FieldPair {
                                NumberField(node, "x", "X 坐标", 960, min = 0, modifier = Modifier.weight(1f))
                                NumberField(node, "y", "Y 坐标", 540, min = 0, modifier = Modifier.weight(1f))
                            }
                            NumberField(node, "duration", "按下时长 ms", 50, min = 0)
                        }
                        RetrySection(node)
                        ParamSection { FailureField(node, "failure", "skip", label = "操作失败时") }
                    }
                    "swipe" -> {
                        ParamSection("滑动坐标") {
                            FieldPair {
                                NumberField(node, "x", "起点 X", 960, min = 0, modifier = Modifier.weight(1f))
                                NumberField(node, "y", "起点 Y", 800, min = 0, modifier = Modifier.weight(1f))
                            }
                            FieldPair {
                                NumberField(node, "endX", "终点 X", 960, min = 0, modifier = Modifier.weight(1f))
                                NumberField(node, "endY", "终点 Y", 300, min = 0, modifier = Modifier.weight(1f))
                            }
                            NumberField(node, "duration", "滑动时长 ms", 300, min = 0)
                        }
                        RetrySection(node)
                        ParamSection { FailureField(node, "failure", "skip", label = "操作失败时") }
                    }
                    "gesture" -> GestureParams(node)
                    "repeatClick" -> {
                        ParamSection("点击位置") {
                            FieldPair {
                                NumberField(node, "x", "X 坐标", 960, min = 0, modifier = Modifier.weight(1f))
                                NumberField(node, "y", "Y 坐标", 540, min = 0, modifier = Modifier.weight(1f))
                            }
                            FieldPair {
                                NumberField(node, "count", "点击次数", 3, min = 1, max = 999, modifier = Modifier.weight(1f))
                                NumberField(node, "interval", "间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
                            }
                            FieldPair {
                                NumberField(node, "jitter", "随机抖动 px", 0, min = 0, max = 200, modifier = Modifier.weight(1f))
                                NumberField(node, "duration", "按下时长 ms", 50, min = 0, modifier = Modifier.weight(1f))
                            }
                        }
                        RetrySection(node)
                        ParamSection { FailureField(node, "failure", "skip", label = "操作失败时") }
                    }
                    "wait" -> ParamSection("等待") {
                        NumberField(node, "duration", "等待时间 ms", 1000, min = 0)
                    }
                    "log" -> ParamSection("日志") {
                        TextField(node, "text", "日志内容", hint = "运行时会输出到日志面板")
                        ChoiceRow(node, "level", "日志等级", listOf("info" to "信息", "warn" to "警告", "error" to "错误"), "info")
                    }
                    "toastLog" -> ParamSection("弹窗提示") {
                        TextField(node, "text", "提示内容", hint = "运行时会显示系统短提示并写入日志")
                        InfoNotice("短提示不会阻塞任务，消失后继续执行后续步骤。", compact = true)
                    }
                    "sequence" -> ParamSection("顺序组") {
                        InfoNotice("顺序组本身没有运行参数。返回大纲后，在组内添加、移动步骤即可。", compact = true)
                    }
                    "repeat" -> RepeatParams(node)
                    "condition" -> {
                        ParamSection("条件") { ConditionFields(node, allowClick = true) }
                        ParamSection("分支") {
                            val thenCount = node.optJSONArray("then")?.length() ?: 0
                            val elseCount = node.optJSONArray("else")?.length() ?: 0
                            Text("如果分支：$thenCount 个直接步骤；否则分支：$elseCount 个直接步骤。",
                                fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("返回大纲后，可在「如果 / 否则」下继续添加步骤。",
                                fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    "imageSwitch" -> ImageSwitchParams(node)
                    "break", "continue" -> ParamSection("循环控制") {
                        InfoNotice(
                            if (type == "break") "跳出最近一层循环，继续执行循环之后的步骤。"
                            else "跳过当前轮剩余步骤，直接进入下一轮。",
                            compact = true
                        )
                    }
                    "endRound" -> ParamSection("结束本轮") {
                        InfoNotice("结束当前整任务轮次；外层如果还有循环或队列，会按任务设置继续。", compact = true)
                    }
                    "pause" -> ParamSection("暂停运行") {
                        TextField(node, "text", "暂停提示（选填）", hint = "留空时使用默认提示，例如：请手动处理后点击继续")
                        BoolRow(node, "toast", "暂停时弹出屏幕短提示", true)
                        InfoNotice("运行到此步骤会暂停任务并冻结计时；点击悬浮条、控制台或通知栏的「继续」后往下执行，点「停止」直接结束。", compact = true)
                    }
                    "stop" -> ParamSection("停止运行") {
                        InfoNotice("终止当前任务和后续队列，与任务运行设置里的停止行为一致。", compact = true)
                    }
                    "anchor" -> ParamSection("锚点") {
                        TextField(node, "name", "锚点名称", hint = "1～20 个中英文、数字、下划线或短横线")
                        InfoNotice("锚点只能放在主流程顶层；失败处理里的「跳转到」会从这里继续往下执行。", compact = true)
                    }
                    "onError" -> {
                        ParamSection("异常兜底") {
                            ChoiceRow(
                                node, "mode", "出错后",
                                listOf("stop" to "执行后停止", "restart" to "执行后重跑", "pause" to "执行后暂停"),
                                "stop"
                            )
                            FieldPair {
                                NumberField(node, "retries", "重跑次数", 1, min = 0, max = 5, modifier = Modifier.weight(1f))
                                NumberField(node, "delay", "重跑前等待 ms", 1000, min = 0, max = 60000, modifier = Modifier.weight(1f))
                            }
                            InfoNotice("兜底步骤只在流程出错时执行，不参与正常顺序；选择「执行后暂停」时，处理完点击「继续」将回到开头重跑（受重跑次数限制）。素材缺失、截屏不可用不会触发兜底。", compact = true)
                        }
                    }
                    "image" -> ImageParams(node)
                    "imageNearCenter" -> ImageParams(node, nearCenter = true)
                    "imageStreak" -> ImageStreakParams(node)
                    "text" -> TextParams(node)
                    "waitCondition" -> WaitConditionParams(node)
                    "waitImageAppear", "waitImageGone" -> {
                        ParamSection("识别内容") {
                            AssetField(node, "asset")
                            ThresholdField(node)
                            RegionField(node)
                        }
                        ParamSection("等待与重试") {
                            FieldPair {
                                NumberField(node, "timeout", "最长等待 ms", 10000, min = 0, modifier = Modifier.weight(1f))
                                NumberField(node, "poll", "轮询间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
                            }
                            RetryFields(node)
                        }
                        ParamSection { FailureField(node, "onTimeout", "skip", label = "超时后", includeContinue = true) }
                    }
                    "waitImageAppearGone" -> WaitImageAppearGoneParams(node)
                    "waitStable" -> WaitStableParams(node)
                    "waitClick" -> WaitClickParams(node)
                    "multiImage" -> MultiImageParams(node)
                    "dialogClear" -> DialogClearParams(node)
                    "waitEvent" -> WaitEventParams(node)
                    "switchCase" -> SwitchCaseParams(node)
                }
                }
            }
            }
            if (node.optString("type") != "switchCase") {
                TextButton(
                    onClick = {
                        draft.templateSaveError = null
                        draft.templateSaveNodeId = id
                    },
                    enabled = !running && !draft.templateSaveBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("保存为模板", color = Color(AppPalette.PRIMARY), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            val nodeType = node.optString("type")
            val canDelete = canDeleteNode(document, id)
            TextButton(
                onClick = { draft.deleteId = id },
                enabled = !running && canDelete,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                Text(
                    if (nodeType == "switchCase") {
                        if (canDelete) "删除命中分支" else "至少保留 1 个命中分支"
                    } else "删除此步骤",
                    color = if (!running && canDelete) Color(AppPalette.ERROR) else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(24.dp))
        }
        }
    }
    draft.deleteId?.let { DeleteNodeDialog(it, running) }
    draft.imageTarget?.let { target -> ImagePickerSheet(target, running) }
    draft.templateSaveNodeId?.let { nodeId -> TemplateSaveSheet(nodeId) }
}

/** 保存步骤为常用模板的名称/说明弹窗；参数页和大纲操作菜单共用。 */
@Composable
internal fun FlowEditorActivity.TemplateSaveSheet(nodeId: String) {
    val node = draft.document?.find(nodeId)?.node
    if (node == null) {
        LaunchedEffect(nodeId) { draft.templateSaveNodeId = null }
        return
    }
    TemplateInfoSheet(
        title = "保存为模板",
        subtitle = "保存后可在模块库「常用模板」中插入，所有任务均可使用。",
        initialName = stepTitle(node).take(50),
        initialDescription = "",
        confirmLabel = "保存模板",
        busy = draft.templateSaveBusy,
        error = draft.templateSaveError,
        onDismiss = {
            if (!draft.templateSaveBusy) {
                draft.templateSaveNodeId = null
                draft.templateSaveError = null
            }
        },
        onConfirm = { name, description -> saveNodeAsTemplate(nodeId, name, description) }
    )
}

@Composable
private fun FlowEditorActivity.RunningReadOnlyCard(node: JSONObject, paused: Boolean) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    ParamSection(if (paused) "已暂停 · 只读" else "运行中 · 只读") {
        InfoNotice(
            if (paused) "任务已暂停。为避免恢复后脚本与流程不一致，停止后才能修改参数。"
            else "任务正在运行。为避免运行中的脚本与流程不一致，停止后才能修改参数。",
            warning = true, compact = true
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FlowIconTile(node.optString("type"), small = true)
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                Text(node.optString("title").ifBlank { FlowModuleCatalog.displayName(node) },
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(FlowModuleCatalog.summary(node), fontSize = 9.sp, lineHeight = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (node.optBoolean("enabled", true)) "已启用" else "已停用",
                fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FlowEditorActivity.ParamHeader(node: JSONObject, running: Boolean) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val id = node.optString("id")
    SectionCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            DesignField(
                "步骤名称",
                node.optString("title"),
                { value -> mutate { document -> document.setTitle(id, value) } },
                "留空时显示模块名称",
                compact = true
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("启用此步骤", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("关闭后保留参数，但运行时会跳过", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowSwitch(
                    checked = node.optBoolean("enabled", true),
                    enabled = !running
                ) { value -> mutate { document -> document.setEnabled(id, value) } }            }
            Text("${FlowModuleCatalog.displayName(node)} · ${node.optString("type")}",
                fontSize = 8.5.sp, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FlowEditorActivity.ParamSection(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    SectionCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!title.isNullOrBlank()) Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun FlowEditorActivity.ImageTypeConvertSection(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val id = node.optString("id")
    val currentType = node.optString("type")
    val imageCount = if (currentType == "multiImage") {
        FlowModuleCatalog.properties(node).optJSONArray("images")?.length() ?: 0
    } else 0
    ParamSection("组件类型") {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FlowModuleCatalog.convertibleImageDefinitions().forEach { def ->
                FilterChip(
                    selected = def.type == currentType,
                    onClick = { convertImageNode(id, def.type) },
                    colors = flowFilterChipColors(),
                    label = { Text(def.label, fontSize = 10.sp) }
                )
            }
        }
        Text(
            if (currentType == "multiImage" && imageCount > 1) {
                "切换为单图组件时将保留第 1 张有效图片，其余通用参数自动保留"
            } else {
                "可一键互转找图类组件，自动保留图片、阈值、区域等通用参数"
            },
            fontSize = 8.5.sp,
            lineHeight = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FlowEditorActivity.FieldPair(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun FlowEditorActivity.NumberField(
    node: JSONObject,
    key: String,
    label: String,
    default: Int,
    min: Int? = null,
    max: Int? = null,
    hint: String = "",
    allowNegative: Boolean = false,
    modifier: Modifier = Modifier
) {
    val current = FlowModuleCatalog.properties(node).optInt(key, default)
    var text by remember(node.optString("id"), node.optString("type"), key) { mutableStateOf(current.toString()) }
    val parsed = text.trim().toIntOrNull()
    val invalid = text.isBlank() || parsed == null ||
        (min != null && parsed < min) || (max != null && parsed > max)
    DesignField(
        label = label,
        value = text,
        onValueChange = { value ->
            text = value
            val number = value.trim().toIntOrNull()
            if (number != null && (min == null || number >= min) && (max == null || number <= max)) {
                mutate { FlowModuleCatalog.putProperty(node, key, number) }
            }
        },
        hint = hint,
        keyboardType = if (allowNegative) KeyboardType.Text else KeyboardType.Number,
        modifier = modifier,
        error = if (invalid && text.isNotBlank()) {
            "请输入 ${min ?: "不限"}～${max ?: "不限"} 的整数"
        } else if (text.isBlank()) "不能为空" else null,
        compact = true
    )
}

@Composable
private fun FlowEditorActivity.DecimalField(
    node: JSONObject,
    key: String,
    label: String,
    default: Double,
    min: Double = 0.0,
    max: Double? = null,
    hint: String = "",
    modifier: Modifier = Modifier
) {
    val current = FlowModuleCatalog.properties(node).optDouble(key, default)
    var text by remember(node.optString("id"), node.optString("type"), key) {
        mutableStateOf(FlowModuleCatalog.formatSeconds(current))
    }
    val parsed = text.trim().toDoubleOrNull()
    val invalid = text.isBlank() || parsed == null || !parsed.isFinite() ||
        parsed < min || (max != null && parsed > max)
    DesignField(
        label = label,
        value = text,
        onValueChange = { value ->
            text = value
            val number = value.trim().toDoubleOrNull()
            if (number != null && number.isFinite() && number >= min && (max == null || number <= max)) {
                mutate { FlowModuleCatalog.putProperty(node, key, number) }
            }
        },
        hint = hint,
        keyboardType = KeyboardType.Decimal,
        modifier = modifier,
        error = if (invalid && text.isNotBlank()) {
            "请输入 ${FlowModuleCatalog.formatSeconds(min)}～${max?.let(FlowModuleCatalog::formatSeconds) ?: "不限"} 的数字"
        } else if (text.isBlank()) "不能为空" else null,
        compact = true
    )
}

@Composable
private fun FlowEditorActivity.TextField(
    node: JSONObject,
    key: String,
    label: String,
    hint: String = "",
    modifier: Modifier = Modifier
) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val value = FlowModuleCatalog.properties(node).optString(key)
    DesignField(
        label = label,
        value = value,
        onValueChange = { next -> mutate { FlowModuleCatalog.putProperty(node, key, next) } },
        hint = hint,
        modifier = modifier,
        compact = true
    )
}

@Composable
private fun FlowEditorActivity.ChoiceRow(
    node: JSONObject,
    key: String,
    label: String?,
    options: List<Pair<String, String>>,
    default: String
) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val current = FlowModuleCatalog.properties(node).optString(key, default)
    val all = if (options.any { it.first == current }) options else options + (current to "当前：$current")
    Column(Modifier.fillMaxWidth()) {
        if (label != null) Text(label, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = if (label == null) 0.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            all.forEach { (value, text) ->
                FilterChip(
                    selected = current == value,
                    onClick = { mutate { FlowModuleCatalog.putProperty(node, key, value) } },
                    colors = flowFilterChipColors(),
                    label = { Text(text, fontSize = 10.sp) }
                )
            }
        }
    }
}

@Composable
private fun FlowEditorActivity.SelectionRow(
    node: JSONObject,
    key: String,
    label: String,
    options: List<Pair<String, String>>,
    default: String
) = ChoiceRow(node, key, label, options, default)

@Composable
private fun FlowEditorActivity.BoolRow(
    node: JSONObject,
    key: String,
    label: String,
    default: Boolean
) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val current = FlowModuleCatalog.properties(node).optBoolean(key, default)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        FlowSwitch(
            checked = current,
            enabled = true
        ) { value -> mutate { FlowModuleCatalog.putProperty(node, key, value) } }
    }
}

@Composable
private fun FlowEditorActivity.AssetField(node: JSONObject, field: String, label: String = "图片素材") {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val asset = FlowModuleCatalog.properties(node).optString(field)
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 4.dp))
        AssetRow(asset) { openImagePicker(FlowImageTarget(node.optString("id"), field)) }
    }
}

@Composable
private fun FlowEditorActivity.AssetRow(asset: String, onPick: () -> Unit) {
    val name = asset.replace('\\', '/').removePrefix("images/")
    val info = draft.assets.firstOrNull { it.file.name == name }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(AppPalette.SURFACE_CONTAINER_LOW),
        shape = RoundedCornerShape(11.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (info != null) {
                AssetThumbnail(info.file, info.file.lastModified(), info.sizeBytes, Modifier.size(42.dp))
            } else {
                IconTileLocal(R.drawable.ic_tool_shot, small = true)
            }
            Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                Text(name.ifBlank { "未选择图片" }, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(info?.let { "${it.dimensionText()} · ${it.sizeText()}" } ?: "从任务素材中选择",
                    fontSize = 8.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
            TextButton(onClick = onPick) { Text(if (name.isBlank()) "选择" else "更换", fontSize = 10.sp) }
        }
    }
}

@Composable
private fun FlowEditorActivity.ThresholdField(node: JSONObject, key: String = "threshold", label: String = "匹配阈值") {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val raw = FlowModuleCatalog.properties(node).optDouble(key, 0.9).coerceIn(0.0, 1.0).toFloat()
    var value by remember(node.optString("id"), node.optString("type"), key) { mutableStateOf(raw) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("${(value * 100).roundToInt()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                color = Color(AppPalette.PRIMARY))
        }
        FlowSlider(
            value = value,
            onValueChange = { next ->
                value = next
                val rounded = (next * 100).roundToInt() / 100.0
                mutate { FlowModuleCatalog.putProperty(node, key, rounded) }
            }
        )
    }
}

@Composable
private fun FlowEditorActivity.RegionField(node: JSONObject, label: String = "识别区域 [X,Y,宽,高]") {
    TextField(node, "region", label, "留空表示全屏；示例 [0,0,1080,1920]")
}

@Composable
private fun FlowEditorActivity.PercentField(
    node: JSONObject,
    key: String,
    label: String,
    default: Double,
    hint: String = "",
    modifier: Modifier = Modifier
) {
    val current = FlowModuleCatalog.properties(node).optDouble(key, default).coerceIn(0.0, 1.0)
    var text by remember(node.optString("id"), node.optString("type"), key) {
        mutableStateOf(FlowModuleCatalog.formatPercent(current))
    }
    val parsed = text.trim().toDoubleOrNull()
    val invalid = text.isBlank() || parsed == null || !parsed.isFinite() || parsed < 0.0 || parsed > 100.0
    DesignField(
        label = label,
        value = text,
        onValueChange = { value ->
            text = value
            val number = value.trim().toDoubleOrNull()
            if (number != null && number.isFinite() && number >= 0.0 && number <= 100.0) {
                val fraction = java.math.BigDecimal.valueOf(number)
                    .divide(java.math.BigDecimal(100))
                    .toDouble()
                mutate { FlowModuleCatalog.putProperty(node, key, fraction) }
            }
        },
        hint = hint,
        keyboardType = KeyboardType.Decimal,
        modifier = modifier,
        error = if (invalid && text.isNotBlank()) "请输入 0～100 的百分比" else if (text.isBlank()) "不能为空" else null,
        compact = true
    )
}

@Composable
private fun FlowEditorActivity.RetryFields(node: JSONObject) {
    FieldPair {
        NumberField(node, "retries", "失败重试次数", 0, min = 0, max = 5, modifier = Modifier.weight(1f))
        NumberField(node, "retryGap", "重试间隔 ms", 500, min = 50, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun FlowEditorActivity.RetrySection(node: JSONObject) {
    ParamSection("失败重试") { RetryFields(node) }
}

@Composable
private fun FlowEditorActivity.FailureField(
    node: JSONObject,
    key: String,
    default: String,
    label: String = "失败处理",
    includeContinue: Boolean = false,
    includeSkip: Boolean = true
) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val anchors = draft.document?.flatten()
        ?.filter { it.node.optString("type") == "anchor" }
        ?.mapNotNull { FlowModuleCatalog.properties(it.node).optString("name").takeIf(String::isNotBlank) }
        .orEmpty()
    val options = buildList {
        if (includeContinue) add("continue" to "继续下一步")
        add("stop" to "停止报错")
        add("pause_retry" to "暂停后重试")
        add("pause" to "暂停后继续")
        if (includeSkip) add("skip" to "记录跳过")
        add("start" to "回到开头")
        anchors.forEach { add("goto:$it" to "跳转：$it") }
    }
    ChoiceRow(node, key, label, options, default)
}

@Composable
private fun FlowEditorActivity.ConditionFields(node: JSONObject, allowClick: Boolean = false) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    ConditionPart(node, "conditionKind", "conditionValue", "conditionThreshold", "检测内容")
    ChoiceRow(
        node, "combine", "条件组合",
        listOf("single" to "单个", "all" to "全部满足", "any" to "任一满足", "not" to "条件不满足"),
        "single"
    )
    val combine = FlowModuleCatalog.properties(node).optString("combine", "single")
    if (allowClick && combine == "single") {
        BoolRow(node, "click", "命中后点击", false)
        if (FlowModuleCatalog.properties(node).optBoolean("click", false)) {
            FieldPair {
                NumberField(node, "offsetX", "点击偏移 X", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
                NumberField(node, "offsetY", "点击偏移 Y", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
            }
        }
        InfoNotice("开启后，发现该条件元素会先点击它，再执行「如果」分支。", compact = true)
    }
    if (combine == "all" || combine == "any") {
        Text("第二项条件", fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp))
        ConditionPart(node, "secondKind", "secondValue", "secondThreshold", "第二项检测内容")
    }
}

@Composable
private fun FlowEditorActivity.ConditionPart(
    node: JSONObject,
    kindKey: String,
    valueKey: String,
    thresholdKey: String,
    label: String
) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val kind = FlowModuleCatalog.properties(node).optString(kindKey, "image")
    ChoiceRow(node, kindKey, label, listOf("image" to "图片存在", "text" to "文字存在"), "image")
    if (kind == "text") {
        TextField(node, valueKey, "检测文字", hint = "按包含关系匹配")
    } else {
        AssetField(node, valueKey, "条件图片")
        ThresholdField(node, thresholdKey)
    }
}

@Composable
private fun FlowEditorActivity.RepeatParams(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val props = FlowModuleCatalog.properties(node)
    val mode = props.optString("mode", "count")
    ParamSection("循环方式") {
        ChoiceRow(
            node, "mode", null,
            listOf("count" to "固定次数", "while" to "条件成立", "until" to "直到满足", "forever" to "持续循环"),
            "count"
        )
        if (mode == "count") {
            NumberField(node, "count", "重复次数", 5, min = 1, max = 999999)
        } else {
            NumberField(node, "interval", "轮间隔 ms", 300, min = 50,
                hint = if (mode == "forever") "每轮之间至少间隔 50 ms" else "条件循环每轮之间至少间隔 50 ms")
        }
    }
    if (mode == "while" || mode == "until") {
        ParamSection("循环条件") { ConditionFields(node) }
        ParamSection("安全上限") {
            FieldPair {
                NumberField(node, "maxIterations", "最多执行次数", 0, min = 0, modifier = Modifier.weight(1f),
                    hint = "0 表示不限制")
                NumberField(node, "maxDuration", "最长时长 ms", 0, min = 0, modifier = Modifier.weight(1f),
                    hint = "0 表示不限制")
            }
        }
    }
    ParamSection("循环体") {
        val count = node.optJSONArray("children")?.length() ?: 0
        Text("循环体当前有 $count 个直接步骤。返回大纲后可在循环内继续添加。",
            fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        InfoNotice("循环体不能为空，保存时会由流程编译器校验。", compact = true)
    }
}

@Composable
private fun FlowEditorActivity.ImageParams(node: JSONObject, nearCenter: Boolean = false) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val props = FlowModuleCatalog.properties(node)
    ParamSection("识别内容") {
        AssetField(node, "asset")
        ThresholdField(node)
        RegionField(node)
        if (nearCenter) {
            InfoNotice("同一张图片出现多次时，取离屏幕中心最近的一个，而不是分数最高的。", compact = true)
        }
    }
    ParamSection("等待与重试") {
        FieldPair {
            NumberField(node, "timeout", "最长等待 ms", 5000, min = 0, modifier = Modifier.weight(1f))
            NumberField(node, "poll", "轮询间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
        }
        RetryFields(node)
    }
    ParamSection("命中后") {
        ChoiceRow(node, "onMatch", null, listOf("recognize" to "仅识别", "click" to "点击命中位置"), "recognize")
        if (props.optString("onMatch", "recognize") == "click") {
            FieldPair {
                NumberField(node, "offsetX", "点击偏移 X", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
                NumberField(node, "offsetY", "点击偏移 Y", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
            }
        }
    }
    ParamSection {
        FailureField(node, "onMiss", "continue", label = "未命中时", includeContinue = true)
        if (props.optString("onMatch", "recognize") == "click") {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
            FailureField(node, "failure", "skip", label = "点击失败时")
        }
    }
}

@Composable
private fun FlowEditorActivity.ImageStreakParams(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val props = FlowModuleCatalog.properties(node)
    ParamSection("识别内容") {
        AssetField(node, "asset")
        ThresholdField(node)
        RegionField(node)
    }
    ParamSection("连续检测") {
        NumberField(node, "count", "连续次数 n", 3, min = 1, max = 999)
        FieldPair {
            DecimalField(node, "intervalSec", "检测间隔 m（秒）", 1.0, min = 0.05, max = 3600.0,
                modifier = Modifier.weight(1f))
            DecimalField(node, "timeoutSec", "最长检查 x（秒）", 10.0, min = 0.0, max = 86400.0,
                hint = "0 表示不限时", modifier = Modifier.weight(1f))
        }
        InfoNotice("按间隔 m 秒检测 n 次，全部看到才算命中；中途有一次没看到会重新从第 1 次计数，直到超过最长检查时间 x 秒。", compact = true)
        RetryFields(node)
    }
    ParamSection("命中后") {
        ChoiceRow(node, "onMatch", null, listOf("recognize" to "仅识别", "click" to "点击命中位置"), "recognize")
        if (props.optString("onMatch", "recognize") == "click") {
            FieldPair {
                NumberField(node, "offsetX", "点击偏移 X", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
                NumberField(node, "offsetY", "点击偏移 Y", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
            }
        }
    }
    ParamSection {
        FailureField(node, "onMiss", "continue", label = "超时未命中时", includeContinue = true)
        if (props.optString("onMatch", "recognize") == "click") {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
            FailureField(node, "failure", "skip", label = "点击失败时")
        }
    }
}

@Composable
private fun FlowEditorActivity.WaitImageAppearGoneParams(node: JSONObject) {
    ParamSection("识别内容") {
        AssetField(node, "asset")
        ThresholdField(node)
        RegionField(node)
    }
    ParamSection("等待设置") {
        FieldPair {
            DecimalField(node, "appearTimeoutSec", "等待出现 n（秒）", 5.0, min = 0.05, max = 86400.0,
                modifier = Modifier.weight(1f))
            DecimalField(node, "goneTimeoutSec", "等待消失（秒）", 30.0, min = 0.0, max = 86400.0,
                hint = "0 表示一直等", modifier = Modifier.weight(1f))
        }
        NumberField(node, "poll", "轮询间隔 ms", 300, min = 50)
        InfoNotice("先在 n 秒内等待图片出现；出现后再持续检测，直到图片消失或超过消失等待时长。", compact = true)
        RetryFields(node)
    }
    ParamSection {
        FailureField(node, "onAppearTimeout", "skip", label = "未出现超时后", includeContinue = true)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
        FailureField(node, "onGoneTimeout", "skip", label = "未消失超时后", includeContinue = true)
    }
}

@Composable
private fun FlowEditorActivity.TextParams(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val props = FlowModuleCatalog.properties(node)
    ParamSection("识别内容") {
        TextField(node, "text", "查找文字", hint = "识别屏幕上出现的文字")
        ChoiceRow(node, "match", "匹配方式", listOf("contains" to "包含", "exact" to "完全相同"), "contains")
        RegionField(node)
    }
    ParamSection("等待与重试") {
        FieldPair {
            NumberField(node, "timeout", "最长等待 ms", 5000, min = 0, modifier = Modifier.weight(1f))
            NumberField(node, "poll", "轮询间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
        }
        RetryFields(node)
    }
    ParamSection("命中后") {
        ChoiceRow(node, "onMatch", null, listOf("recognize" to "仅识别", "click" to "点击命中位置"), "recognize")
    }
    ParamSection {
        FailureField(node, "onMiss", "continue", label = "未命中时", includeContinue = true)
        if (props.optString("onMatch", "recognize") == "click") {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
            FailureField(node, "failure", "skip", label = "点击失败时")
        }
    }
}

@Composable
private fun FlowEditorActivity.WaitConditionParams(node: JSONObject) {
    ParamSection("等待条件") {
        ConditionFields(node)
    }
    ParamSection("等待与重试") {
        FieldPair {
            NumberField(node, "timeout", "最长等待 ms", 10000, min = 0, modifier = Modifier.weight(1f))
            NumberField(node, "poll", "轮询间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
        }
        RetryFields(node)
    }
    ParamSection { FailureField(node, "onTimeout", "skip", label = "超时后", includeContinue = true) }
}

@Composable
private fun FlowEditorActivity.WaitClickParams(node: JSONObject) {
    ParamSection("识别内容") {
        AssetField(node, "asset")
        ThresholdField(node)
        RegionField(node)
    }
    ParamSection("等待与点击") {
        FieldPair {
            NumberField(node, "timeout", "最长等待 ms", 10000, min = 0, modifier = Modifier.weight(1f),
                hint = "0 表示一直等待")
            NumberField(node, "poll", "轮询间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
        }
        FieldPair {
            NumberField(node, "offsetX", "点击偏移 X", 0, min = -2000, max = 2000,
                allowNegative = true, modifier = Modifier.weight(1f))
            NumberField(node, "offsetY", "点击偏移 Y", 0, min = -2000, max = 2000,
                allowNegative = true, modifier = Modifier.weight(1f))
        }
        NumberField(node, "duration", "按下时长 ms", 50, min = 1, max = 60000)
        BoolRow(node, "stable", "点击后等界面稳定", false)
        FieldPair {
            NumberField(node, "afterWait", "点击后等待 ms", 0, min = 0, modifier = Modifier.weight(1f))
            NumberField(node, "clickRetry", "点击重定位次数", 2, min = 0, max = 5, modifier = Modifier.weight(1f))
        }
    }
    ParamSection("失败重试") {
        FieldPair {
            NumberField(node, "retries", "整体重试次数", 0, min = 0, max = 5, modifier = Modifier.weight(1f))
            NumberField(node, "retryGap", "重试间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
        }
        FieldPair {
            NumberField(node, "missLimit", "未命中上限", 0, min = 0, modifier = Modifier.weight(1f),
                hint = "0 表示不限")
            Spacer(Modifier.weight(1f))
        }
    }
    ParamSection {
        FailureField(node, "onMiss", "skip", label = "未命中时", includeContinue = true)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
        ChoiceRow(
            node, "failure", "重定位后仍点击失败",
            listOf("stop" to "停止报错", "skip" to "记录跳过", "pause_retry" to "暂停后重试", "pause" to "暂停后继续"),
            "skip"
        )
    }
}

@Composable
private fun FlowEditorActivity.MultiImageParams(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val props = FlowModuleCatalog.properties(node)
    ParamSection("匹配方式") {
        ChoiceRow(node, "matchMode", null, listOf("any" to "任一命中", "all" to "全部存在"), "any")
        MultiImageEditor(node)
        RegionField(node)
    }
    ParamSection("等待与重试") {
        FieldPair {
            NumberField(node, "timeout", "最长等待 ms", 5000, min = 0, modifier = Modifier.weight(1f))
            NumberField(node, "poll", "轮询间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
        }
        RetryFields(node)
    }
    ParamSection("命中后") {
        ChoiceRow(node, "onMatch", null, listOf("recognize" to "仅识别", "click" to "点击命中图片"), "recognize")
        if (props.optString("onMatch", "recognize") == "click") {
            FieldPair {
                NumberField(node, "offsetX", "点击偏移 X", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
                NumberField(node, "offsetY", "点击偏移 Y", 0, min = -2000, max = 2000,
                    allowNegative = true, modifier = Modifier.weight(1f))
            }
        }
    }
    ParamSection {
        FailureField(node, "onMiss", "continue", label = "未命中时", includeContinue = true)
        if (props.optString("onMatch", "recognize") == "click") {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
            FailureField(node, "failure", "skip", label = "点击失败时")
        }
    }
}

@Composable
private fun FlowEditorActivity.MultiImageEditor(
    node: JSONObject,
    sectionLabel: String = "匹配图片",
    itemPrefix: String = "图片",
    addLabel: String = "添加匹配图片",
    note: String = "多图匹配需要 1～20 张图片；每张图片的阈值可以单独设置。"
) {
    @Suppress("UNUSED_VARIABLE")
    val version = draft.version
    val props = FlowModuleCatalog.editableProps(node)
    val images = props.optJSONArray("images")
        ?: node.optJSONArray("images")
        ?: JSONArray().also { FlowModuleCatalog.putProperty(node, "images", it) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(sectionLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        for (index in 0 until images.length()) {
            val entry = images.optJSONObject(index) ?: continue
            Column(Modifier.fillMaxWidth().background(Color(AppPalette.SURFACE_CONTAINER_LOW), RoundedCornerShape(11.dp))
                .padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("$itemPrefix ${index + 1}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        mutate {
                            if (images.length() > 1) {
                                images.remove(index)
                                FlowModuleCatalog.putProperty(node, "images", images)
                            }
                        }
                    }, enabled = images.length() > 1) {
                        Text("移除", fontSize = 9.sp, color = Color(AppPalette.ERROR))
                    }
                }
                AssetRow(entry.optString("asset")) {
                    openImagePicker(FlowImageTarget(node.optString("id"), "images", index, "$itemPrefix ${index + 1}"))
                }
                val threshold = entry.optDouble("threshold", 0.9).coerceIn(0.0, 1.0).toFloat()
                var local by remember(node.optString("id"), node.optString("type"), index, images.length()) { mutableStateOf(threshold) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("阈值", fontSize = 10.sp, modifier = Modifier.width(38.dp))
                    FlowSlider(
                        value = local,
                        onValueChange = { next ->
                            local = next
                            val rounded = (next * 100).roundToInt() / 100.0
                            mutate {
                                entry.put("threshold", rounded)
                                FlowModuleCatalog.putProperty(node, "images", images)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Text("${(local * 100).roundToInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        color = Color(AppPalette.PRIMARY), modifier = Modifier.width(38.dp))
                }
            }
        }
        TextButton(
            onClick = {
                mutate {
                    val current = FlowModuleCatalog.editableProps(node).optJSONArray("images")
                        ?: node.optJSONArray("images")
                        ?: JSONArray()
                    if (current.length() < 20) {
                        current.put(JSONObject().put("asset", "").put("threshold", 0.9))
                        FlowModuleCatalog.putProperty(node, "images", current)
                    }
                }
            },
            enabled = images.length() < 20
        ) {
            AppIcon(R.drawable.ic_add, modifier = Modifier.size(14.dp))
            Text(addLabel, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp))
        }
        InfoNotice(note, compact = true)
    }
}

@Composable
private fun FlowEditorActivity.GestureParams(node: JSONObject) {
    val nodeId = node.optString("id")
    var pointsText by remember(nodeId) {
        mutableStateOf(FlowModuleCatalog.formatGesturePoints(FlowModuleCatalog.properties(node).optJSONArray("points")))
    }
    val parsedPoints = FlowModuleCatalog.parseGesturePoints(pointsText)
    ParamSection("轨迹与时长") {
        NumberField(node, "duration", "手势时长 ms", 300, min = 1, max = 60000)
        DesignField(
            label = "轨迹点（x,y；用分号或换行分隔）",
            value = pointsText,
            onValueChange = { value ->
                pointsText = value
                val parsed = FlowModuleCatalog.parseGesturePoints(value)
                if (parsed != null) {
                    mutate { FlowModuleCatalog.putProperty(node, "points", parsed) }
                }
            },
            hint = "当前共 ${parsedPoints?.length() ?: 0} 个轨迹点；录制生成的多段手势也可直接在此查看或微调",
            error = if (parsedPoints == null) {
                "至少需要 2 个非负 x,y 坐标（最多 256 个），例如：960,800; 960,300"
            } else null,
            compact = true,
            singleLine = false,
            maxLines = 5
        )
    }
    RetrySection(node)
    ParamSection { FailureField(node, "failure", "skip", label = "操作失败时") }
}

@Composable
private fun FlowEditorActivity.ImageSwitchParams(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val children = node.optJSONArray("children") ?: JSONArray()
    val cases = (0 until children.length()).mapNotNull { index ->
        children.optJSONObject(index)?.takeIf { it.optString("type") == "switchCase" }
    }
    ParamSection("等待与重试") {
        FieldPair {
            NumberField(node, "timeout", "最长等待 ms", 5000, min = 0,
                hint = "0 表示一直等待", modifier = Modifier.weight(1f))
            NumberField(node, "poll", "轮询间隔 ms", 300, min = 50, modifier = Modifier.weight(1f))
        }
        RetryFields(node)
    }
    ParamSection("命中分支") {
        cases.forEachIndexed { index, caseNode ->
            val caseId = caseNode.optString("id")
            val caseProps = FlowModuleCatalog.properties(caseNode)
            val stepCount = caseNode.optJSONArray("children")?.length() ?: 0
            Column(
                Modifier.fillMaxWidth()
                    .background(Color(AppPalette.SURFACE_CONTAINER_LOW), RoundedCornerShape(11.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("命中 ${index + 1}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    Text("$stepCount 个步骤", fontSize = 8.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 4.dp))
                    TextButton(
                        onClick = {
                            mutate {
                                val currentChildren = node.optJSONArray("children") ?: return@mutate
                                val currentCount = (0 until currentChildren.length()).count {
                                    currentChildren.optJSONObject(it)?.optString("type") == "switchCase"
                                }
                                if (currentCount <= 1) return@mutate
                                val removeIndex = (0 until currentChildren.length()).firstOrNull {
                                    currentChildren.optJSONObject(it)?.optString("id") == caseId
                                }
                                if (removeIndex != null) currentChildren.remove(removeIndex)
                            }
                        },
                        enabled = cases.size > 1
                    ) {
                        Text("移除", fontSize = 9.sp, color = Color(AppPalette.ERROR))
                    }
                }
                AssetRow(caseProps.optString("asset")) {
                    openImagePicker(FlowImageTarget(caseId, "asset", label = "命中图片 ${index + 1}"))
                }
                ThresholdField(caseNode)
                RegionField(caseNode)
                BoolRow(caseNode, "click", "命中后点击", false)
                if (caseProps.optBoolean("click", false)) {
                    ChoiceRow(
                        caseNode, "failure", "点击失败时",
                        listOf("skip" to "记录跳过", "stop" to "停止报错", "pause" to "暂停后继续"),
                        "skip"
                    )
                }
            }
        }
        TextButton(
            onClick = {
                mutate {
                    val current = node.optJSONArray("children") ?: JSONArray().also { node.put("children", it) }
                    val currentCount = (0 until current.length()).count {
                        current.optJSONObject(it)?.optString("type") == "switchCase"
                    }
                    if (currentCount < 20) {
                        current.put(FlowModuleCatalog.createSwitchCase())
                        expandPath(node.optString("id"))
                    }
                }
            },
            enabled = cases.size < 20
        ) {
            AppIcon(R.drawable.ic_add, modifier = Modifier.size(14.dp))
            Text("添加命中分支", fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp))
        }
        InfoNotice("图片分支需要 1～20 个命中项；返回大纲后可在每个命中分支和「都不命中」下添加子步骤。", compact = true)
    }
    ParamSection("都不命中时") {
        FailureField(node, "onMiss", "continue", label = "都不命中时", includeContinue = true)
        InfoNotice("未命中任何分支时，会先执行「都不命中」分支内的步骤，再按上面的方式继续或报错。", compact = true)
    }
}

@Composable
private fun FlowEditorActivity.SwitchCaseParams(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val props = FlowModuleCatalog.properties(node)
    ParamSection("识别内容") {
        AssetField(node, "asset", "命中图片")
        ThresholdField(node)
        RegionField(node)
    }
    ParamSection("命中后") {
        BoolRow(node, "click", "命中后点击", false)
        if (props.optBoolean("click", false)) {
            ChoiceRow(
                node, "failure", "点击失败时",
                listOf("skip" to "记录跳过", "stop" to "停止报错", "pause" to "暂停后继续"),
                "skip"
            )
        }
    }
    ParamSection("分支步骤") {
        val count = node.optJSONArray("children")?.length() ?: 0
        Text(
            "当前分支有 $count 个直接步骤。返回大纲后可在该命中分支内继续添加或调整步骤。",
            fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FlowEditorActivity.WaitStableParams(node: JSONObject) {
    ParamSection("检测设置") {
        RegionField(node, "检测区域 [X,Y,宽,高]")
        ChoiceRow(
            node, "precision", "采样精度",
            listOf("low" to "低", "medium" to "中", "high" to "高"),
            "medium"
        )
        PercentField(
            node, "diff", "变化阈值 %", 0.02,
            hint = "相邻帧像素变化比例不超过此值视为稳定，范围 0～100%"
        )
        FieldPair {
            NumberField(node, "frames", "连续稳定帧数", 2, min = 1, max = 10, modifier = Modifier.weight(1f))
            NumberField(node, "poll", "检查间隔 ms", 200, min = 50, modifier = Modifier.weight(1f))
        }
    }
    ParamSection("等待与重试") {
        NumberField(node, "timeout", "最长等待 ms", 10000, min = 0, hint = "0 表示一直等到手动停止")
        RetryFields(node)
    }
    ParamSection("超时后") {
        FailureField(node, "onTimeout", "continue", label = "超时后", includeContinue = true)
    }
}

@Composable
private fun FlowEditorActivity.DialogClearParams(node: JSONObject) {
    ParamSection("弹窗图片") {
        MultiImageEditor(
            node,
            sectionLabel = "弹窗图片",
            itemPrefix = "弹窗",
            addLabel = "添加弹窗图片",
            note = "弹窗清理需要 1～20 张图片；按顺序识别并点击命中项，每张图片阈值可单独设置。"
        )
    }
    ParamSection("清理策略") {
        FieldPair {
            NumberField(node, "poll", "单轮间隔 ms", 200, min = 50, modifier = Modifier.weight(1f))
            NumberField(node, "emptyRounds", "连续无命中轮数", 3, min = 1, max = 20, modifier = Modifier.weight(1f))
        }
        FieldPair {
            NumberField(node, "maxDuration", "最长运行 ms", 0, min = 0, hint = "0 表示不限", modifier = Modifier.weight(1f))
            NumberField(node, "maxClicks", "点击上限", 0, min = 0, hint = "0 表示不限", modifier = Modifier.weight(1f))
        }
        ChoiceRow(
            node, "afterClick", "每次点击后",
            listOf("wait" to "固定时长", "stable" to "等界面稳定"),
            "wait"
        )
        NumberField(node, "afterWait", "点击后等待 ms", 300, min = 0)
    }
    ParamSection("异常与结束") {
        ChoiceRow(
            node, "clickFailure", "点击失败时",
            listOf("skip" to "跳过继续", "stop" to "停止报错", "pause" to "暂停后继续"),
            "skip"
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
        ChoiceRow(
            node, "onDone", "清理结束后",
            listOf("continue" to "继续下一步", "stop" to "停止任务"),
            "continue"
        )
    }
}

@Composable
private fun FlowEditorActivity.WaitEventParams(node: JSONObject) {
    @Suppress("UNUSED_VARIABLE") val flowTick = LocalFlowVersion.current
    val props = FlowModuleCatalog.properties(node)
    val mode = props.optString("mode", "duration")
    val waitingImage = mode == "imageAppear" || mode == "imageGone"
    ParamSection("等待方式") {
        ChoiceRow(
            node, "mode", null,
            listOf(
                "duration" to "固定时长",
                "imageAppear" to "直到图片出现",
                "imageGone" to "直到图片消失",
                "forever" to "一直等待"
            ),
            "duration"
        )
        if (waitingImage) {
            AssetField(node, "asset")
            ThresholdField(node)
            RegionField(node)
        }
    }
    ParamSection("时长与心跳") {
        if (mode != "forever") {
            NumberField(
                node, "duration",
                if (mode == "duration") "等待时长 ms" else "最长等待 ms",
                60000,
                min = if (mode == "duration") 50 else 0,
                max = 86_400_000,
                hint = if (mode == "duration") "50 ms～24 小时" else "0 表示一直等到条件满足，最长 24 小时"
            )
        }
        FieldPair {
            NumberField(node, "poll", "检查间隔 ms", 1000, min = 100, modifier = Modifier.weight(1f))
            NumberField(node, "heartbeat", "心跳间隔 ms", 30000, min = 0, max = 600_000,
                hint = "0 表示不输出", modifier = Modifier.weight(1f))
        }
        InfoNotice(
            when (mode) {
                "duration" -> "按检查间隔分段等待，并按时输出心跳日志。"
                "forever" -> "持续等待直到手动停止任务；心跳间隔填 0 表示不输出日志。"
                else -> "最长等待填 0 表示一直等到条件满足；心跳间隔填 0 表示不输出日志。"
            },
            compact = true
        )
        if (waitingImage) {
            RetryFields(node)
        }
    }
    if (waitingImage) {
        ParamSection { FailureField(node, "onTimeout", "continue", label = "超时后", includeContinue = true) }
    }
}

@Composable
private fun FlowEditorActivity.UnsupportedModuleCard(node: JSONObject) {
    ParamSection("只读模块") {
        InfoNotice(
            "「${FlowModuleCatalog.displayName(node)}」暂不支持在 App 内编辑。保存时会原样保留这个节点的全部字段，可前往局域网 Web 编辑器修改。",
            warning = true, compact = true
        )
        Text(
            JSONObject(node.toString()).toString(2),
            fontFamily = FontFamily.Monospace, fontSize = 9.sp, lineHeight = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())
                .background(Color(AppPalette.SURFACE_CONTAINER_LOW), RoundedCornerShape(9.dp))
                .padding(9.dp)
        )
    }
}
