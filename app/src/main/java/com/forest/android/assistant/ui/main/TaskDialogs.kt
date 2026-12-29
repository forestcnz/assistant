package com.forest.android.assistant.ui.main

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.MainActivity.DurationUnit
import com.forest.android.assistant.R
import com.forest.android.assistant.RecordingSummaryActivity
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.flow.FlowCompiler
import com.forest.android.assistant.core.recording.RecordingReview
import com.forest.android.assistant.core.recording.RecordingService
import com.forest.android.assistant.core.task.RunHistory
import com.forest.android.assistant.core.task.ScheduleManager
import com.forest.android.assistant.core.task.TaskLoop
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.performTaskChange
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 任务相关弹层：分层任务详情（无冗余 ⋮ 菜单）与 24dp 底部表单抽屉。 */

@Composable
internal fun MainActivity.TaskMenuDialog(
    taskName: String,
    onDismiss: () -> Unit,
    onEditFlow: () -> Unit,
    onEditScript: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onManageAssets: () -> Unit,
    onLoop: () -> Unit,
    onDesignSize: () -> Unit,
    onSchedule: () -> Unit,
    onExportZip: () -> Unit,
    onHistory: () -> Unit
) {
    val runState by ScriptRunner.state.collectAsState()
    val busy = runState.running || RecordingService.active || taskMutationBusy || taskTransferBusy
    var latestRun by remember(taskName) { mutableStateOf<RunHistory.Entry?>(null) }
    LaunchedEffect(taskName, runState.running) {
        latestRun = withContext(Dispatchers.IO) { RunHistory.read(this@TaskMenuDialog, taskName).firstOrNull() }
    }
    val visual = remember(taskName, taskMetadataVersion) { FlowCompiler.isVisual(this@TaskMenuDialog, taskName) }
    val taskType = if (visual) "流程任务" else "脚本任务"
    val config = remember(taskName, taskMetadataVersion) { TaskManager.readConfig(this@TaskMenuDialog, taskName) }
    val designSizeText = if (config.hasDesignSize()) "${config.designWidth}×${config.designHeight}" else "未设置"
    val loopShort = when (config.loop.mode) {
        TaskLoop.Mode.COUNT -> "${config.loop.count} 次"
        TaskLoop.Mode.DURATION -> "${config.loop.durationSec} 秒"
        TaskLoop.Mode.UNTIL_STOPPED -> "手动停止"
    }
    val scheduleNow = schedules[taskName]

    DetailPage(
        title = "任务详情",
        subtitle = taskType + (latestRun?.let { " · 最近${it.outcome.label}" } ?: " · 尚未运行"),
        onBack = onDismiss,
        compact = true
    ) {
        // 顶部摘要卡片
        SectionCard {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = Color(if (visual) AppPalette.PRIMARY_CONTAINER else AppPalette.BLUE_CONTAINER),
                    contentColor = Color(if (visual) AppPalette.PRIMARY else AppPalette.BLUE),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        AppIcon(if (visual) R.drawable.ic_flow else R.drawable.ic_code, modifier = Modifier.size(24.dp))
                    }
                }
                Column(Modifier.weight(1f).padding(start = 13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            taskName,
                            fontSize = 18.sp,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        StatusBadge(taskType)
                    }
                    Text(
                        config.desc.ifBlank { if (visual) "可视化流程任务" else "JavaScript 脚本任务" },
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (RecordingReview.pending(this@TaskMenuDialog, taskName)) {
            SectionCard {
                DesignRow(
                    "完成录制保存",
                    "查看本次录制摘要、改名或放弃",
                    R.drawable.ic_record,
                    compact = true
                ) {
                    startActivity(
                        Intent(this@TaskMenuDialog, RecordingSummaryActivity::class.java)
                            .putExtra("task_name", taskName)
                    )
                }
            }
        }

        // 单一清晰主操作行
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { if (visual) onEditFlow() else onEditScript() },
                enabled = !runState.running,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(AppPalette.PRIMARY),
                    contentColor = Color(AppPalette.ON_PRIMARY)
                ),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                AppIcon(if (visual) R.drawable.ic_flow else R.drawable.ic_code, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (visual) "编辑流程步骤" else "编辑 task.js",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (visual) {
                Button(
                    onClick = onEditScript,
                    enabled = !runState.running,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(AppPalette.SURFACE_CONTAINER),
                        contentColor = Color(AppPalette.ON_SURFACE_VARIANT)
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("代码", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 3 枚横向可点击参数状态卡
        SectionLabel("运行参数（点击修改）", compact = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ParamStatusTile(
                icon = R.drawable.ic_loop,
                value = loopShort,
                label = "循环执行",
                enabled = !runState.running,
                modifier = Modifier.weight(1f),
                onClick = onLoop
            )
            ParamStatusTile(
                icon = R.drawable.ic_clock,
                value = scheduleNow?.describe() ?: "未设置",
                label = "定时运行",
                warm = scheduleNow != null,
                enabled = true,
                modifier = Modifier.weight(1f),
                onClick = onSchedule
            )
            ParamStatusTile(
                icon = R.drawable.ic_monitor,
                value = designSizeText,
                label = "设计尺寸",
                enabled = !runState.running,
                modifier = Modifier.weight(1f),
                onClick = onDesignSize
            )
        }

        SectionLabel("素材与记录", compact = true)
        WorkCard(Modifier.fillMaxWidth()) {
            DesignRow("素材管理", "预览、裁剪与整理任务图片", R.drawable.ic_tool_shot, compact = true, onClick = onManageAssets)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DesignRow(
                "运行历史",
                latestRun?.let { "最近：${it.outcome.label} · ${it.durationText()}" } ?: "查看每次运行结果与耗时",
                R.drawable.ic_tool_log,
                compact = true,
                onClick = onHistory
            )
        }

        SectionLabel("其他操作", compact = true)
        WorkCard(Modifier.fillMaxWidth()) {
            DesignRow("重命名任务", "保留脚本、素材及定时设置", R.drawable.ic_edit, enabled = !busy, compact = true, onClick = onRename)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DesignRow("导出任务 ZIP", "打包脚本、配置和素材", R.drawable.ic_export, enabled = !taskTransferBusy, compact = true, onClick = onExportZip)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DesignRow("删除任务", "无法撤销，同步移出分组", R.drawable.ic_clear_tasks, enabled = !busy, compact = true, danger = true, onClick = onDelete)
        }
    }
}

@Composable
private fun ParamStatusTile(
    icon: Int,
    value: String,
    label: String,
    enabled: Boolean,
    warm: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                color = Color(if (warm) AppPalette.SAND_CONTAINER else AppPalette.PRIMARY_CONTAINER),
                contentColor = Color(if (warm) AppPalette.ON_SAND_CONTAINER else AppPalette.PRIMARY),
                shape = RoundedCornerShape(9.dp)
            ) {
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                    AppIcon(icon, modifier = Modifier.size(16.dp))
                }
            }
            Text(
                value,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f)
            )
            Text(
                label,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/** 整个任务循环设置：底部 24dp 抽屉。 */
@Composable
internal fun MainActivity.LoopDialog(
    taskName: String,
    mode: TaskLoop.Mode,
    count: String,
    duration: String,
    durationUnit: DurationUnit,
    interval: String,
    onModeChange: (TaskLoop.Mode) -> Unit,
    onCountChange: (String) -> Unit,
    onDurationChange: (String) -> Unit,
    onDurationUnitChange: (DurationUnit) -> Unit,
    onIntervalChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    FormBottomSheet(
        title = "循环执行",
        subtitle = taskName,
        onDismiss = onDismiss,
        footer = { PrimaryAction("保存循环设置", onClick = onSave) }
    ) {
        SectionLabel("选择执行方式", compact = true)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceCard("指定次数", "运行固定次数后结束", mode == TaskLoop.Mode.COUNT, compact = true) { onModeChange(TaskLoop.Mode.COUNT) }
            ChoiceCard("指定执行时间", "到时中断当前轮", mode == TaskLoop.Mode.DURATION, compact = true) { onModeChange(TaskLoop.Mode.DURATION) }
            ChoiceCard("直到手动停止", "持续运行，手动结束", mode == TaskLoop.Mode.UNTIL_STOPPED, compact = true) { onModeChange(TaskLoop.Mode.UNTIL_STOPPED) }
        }
        SectionLabel("运行参数", compact = true)
        if (mode == TaskLoop.Mode.COUNT) {
            DesignField("执行次数", count, onCountChange, "", KeyboardType.Number, compact = true)
        }
        if (mode == TaskLoop.Mode.DURATION) {
            DesignField("执行时长", duration, onDurationChange, "到时中断当前轮。", KeyboardType.Number, compact = true)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DurationUnit.entries.forEach { unit ->
                    FilterChip(durationUnit == unit, { onDurationUnitChange(unit) }, label = { Text(unit.label) })
                }
            }
        }
        if (mode == TaskLoop.Mode.UNTIL_STOPPED) {
            InfoNotice("运行将持续到手动停止；任务出错时也会结束。", compact = true)
        }
        DesignField("两轮间隔 · 秒", interval, onIntervalChange, "设为 0 秒，上一轮完成后立即开始下一轮。", KeyboardType.Number, compact = true)
    }
}

/** 设计尺寸设置：底部 24dp 抽屉。 */
@Composable
internal fun MainActivity.DesignSizeDialog(
    taskName: String,
    width: String,
    height: String,
    onWidthChange: (String) -> Unit,
    onHeightChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    val widthTrimmed = width.trim()
    val heightTrimmed = height.trim()
    val widthBlank = widthTrimmed.isEmpty()
    val heightBlank = heightTrimmed.isEmpty()
    val bothBlank = widthBlank && heightBlank
    val widthParsed = widthTrimmed.toIntOrNull()
    val heightParsed = heightTrimmed.toIntOrNull()
    val valid = bothBlank || (!widthBlank && !heightBlank &&
        widthParsed != null && heightParsed != null && widthParsed > 0 && heightParsed > 0)

    FormBottomSheet(
        title = "设计尺寸",
        subtitle = taskName,
        onDismiss = onDismiss,
        footer = { PrimaryAction("保存设计尺寸", valid, onClick = onSave) }
    ) {
        InfoNotice("用于坐标缩放换算；两项同时留空则关闭缩放，按真机原始像素执行。", compact = true)
        DesignField(
            "设计宽度", width, onWidthChange,
            "基准分辨率宽度（像素），例如 1080。",
            KeyboardType.Number, compact = true,
            error = if (!widthBlank && heightBlank) "请同时填写设计高度" else null
        )
        DesignField(
            "设计高度", height, onHeightChange,
            "基准分辨率高度（像素），例如 2400。",
            KeyboardType.Number, compact = true,
            error = if (!heightBlank && widthBlank) "请同时填写设计宽度" else null
        )
        if (!valid) InfoNotice("请填写正整数的设计宽度和高度，或将两项都留空。", error = true, compact = true)
        else InfoNotice(
            if (bothBlank) "当前关闭缩放：按真机原始像素执行。"
            else "运行时将 ${widthParsed}×${heightParsed} 的设计坐标换算到真机分辨率。",
            compact = true
        )
    }
}

/** 定时任务设置：底部 24dp 抽屉。 */
@Composable
internal fun MainActivity.ScheduleDialog(
    taskName: String,
    current: ScheduleManager.Schedule?,
    type: ScheduleManager.Type,
    value: String,
    onTypeChange: (ScheduleManager.Type) -> Unit,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onCancelSchedule: () -> Unit
) {
    FormBottomSheet(
        title = "定时运行",
        subtitle = taskName,
        onDismiss = onDismiss,
        footer = { PrimaryAction("保存定时设置", onClick = onSave) }
    ) {
        SectionLabel("运行频率", compact = true)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceCard("延时一次", "等待指定时间后，运行一次", type == ScheduleManager.Type.ONCE_AFTER_MINUTES, compact = true) {
                onTypeChange(ScheduleManager.Type.ONCE_AFTER_MINUTES)
            }
            ChoiceCard("固定间隔", "每隔一段时间重复运行", type == ScheduleManager.Type.EVERY_MINUTES, compact = true) {
                onTypeChange(ScheduleManager.Type.EVERY_MINUTES)
            }
            ChoiceCard("每天固定时刻", "每天同一时刻运行", type == ScheduleManager.Type.DAILY_AT, compact = true) {
                onTypeChange(ScheduleManager.Type.DAILY_AT)
            }
        }
        SectionLabel("运行参数", compact = true)
        DesignField(
            when (type) {
                ScheduleManager.Type.ONCE_AFTER_MINUTES -> "延迟时间 · 分钟"
                ScheduleManager.Type.EVERY_MINUTES -> "间隔时间 · 分钟"
                ScheduleManager.Type.DAILY_AT -> "运行时间 · HH:mm"
            },
            value, onValueChange,
            when (type) {
                ScheduleManager.Type.ONCE_AFTER_MINUTES -> "从保存时开始计时。"
                ScheduleManager.Type.EVERY_MINUTES -> "最短间隔为 15 分钟。"
                ScheduleManager.Type.DAILY_AT -> "每天该时刻自动运行。"
            },
            if (type == ScheduleManager.Type.DAILY_AT) KeyboardType.Text else KeyboardType.Number,
            compact = true
        )
        if (current != null) {
            TextButton(onClick = onCancelSchedule) {
                Text("取消当前定时", color = Color(AppPalette.ERROR), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
internal fun MainActivity.RenameTaskDialog(oldName: String) {
    var name by remember(oldName) { mutableStateOf(oldName) }
    val trimmed = name.trim()
    val invalid = trimmed.isBlank() || trimmed.length > 50 || trimmed == "." || trimmed == ".." ||
        trimmed.any { it == '/' || it == '\\' || it.isISOControl() } ||
        tasks.any { it.name == trimmed && it.name != oldName }
    FormBottomSheet(
        title = "重命名任务",
        subtitle = oldName,
        onDismiss = { if (!taskMutationBusy) renamingTask = null },
        busy = taskMutationBusy,
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { SecondaryAction("取消", !taskMutationBusy) { renamingTask = null } }
                Box(Modifier.weight(1f)) {
                    PrimaryAction(if (taskMutationBusy) "正在保存…" else "保存", !invalid && !taskMutationBusy) {
                        performTaskChange({ TaskManager.renameTask(this@RenameTaskDialog, oldName, trimmed) }, "已改名为「$trimmed」") {
                            renamingTask = null
                            menuTask = trimmed
                        }
                    }
                }
            }
        }
    ) {
        DesignField(
            "任务名称",
            name,
            { name = it },
            "脚本、素材与历史记录会一同保留",
            error = if (invalid) "名称非法或与现有任务重复" else null,
            compact = true
        )
        if (schedules.containsKey(oldName)) {
            InfoNotice("定时任务将保留原设置，并从改名后重新计时。", compact = true)
        }
    }
}

@Composable
internal fun MainActivity.CreateTaskDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, TaskManager.Scaffold) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var scaffold by rememberSaveable { mutableStateOf(TaskManager.Scaffold.VISUAL) }
    val selectedScaffold = scaffold
    val trimmed = name.trim()
    val nameError = when {
        trimmed.length > 50 -> "名称最多 50 个字符"
        trimmed.contains('/') || trimmed.contains('\\') || trimmed == "." || trimmed == ".." -> "名称不能包含路径符号"
        tasks.any { it.name == trimmed } -> "该名称已存在，请换一个名称"
        else -> null
    }
    FormBottomSheet(
        title = "新建任务",
        subtitle = "把重复动作，变成一个任务",
        onDismiss = onDismiss,
        footer = {
            PrimaryAction("创建任务", enabled = trimmed.isNotBlank() && nameError == null, icon = R.drawable.ic_add) {
                onConfirm(trimmed, selectedScaffold)
            }
        }
    ) {
        Column {
            Text("任务名称", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Box(
                Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 44.dp)
                    .background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
                    .border(
                        1.dp,
                        if (nameError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(Color(AppPalette.PRIMARY)),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (name.isEmpty()) {
                            Text("例如：每日签到", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        inner()
                    }
                )
            }
            Text(
                nameError ?: "使用易于辨认的名称，最多 50 个字符。",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = if (nameError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 5.dp, start = 2.dp)
            )
        }
        SectionLabel("从一个模板开始", compact = true)
        TaskManager.Scaffold.entries.forEach { option ->
            val icon = when (option) {
                TaskManager.Scaffold.VISUAL -> R.drawable.ic_flow
                TaskManager.Scaffold.SIGN_IN -> R.drawable.ic_check
                TaskManager.Scaffold.FIND_IMAGE -> R.drawable.ic_tool_shot
                else -> R.drawable.ic_code
            }
            val desc = when (option) {
                TaskManager.Scaffold.BLANK -> "从一段基础脚本自由开始"
                TaskManager.Scaffold.VISUAL -> "用步骤树编排点击、找图和条件"
                TaskManager.Scaffold.SIGN_IN -> "常用的点击与等待示例"
                TaskManager.Scaffold.FIND_IMAGE -> "学习图片识别和自动点击"
            }
            ChoiceCard(option.label, desc, selectedScaffold == option, icon = icon, compact = true) { scaffold = option }
        }
        InfoNotice(
            if (scaffold == TaskManager.Scaffold.VISUAL) "创建后会直接进入流程编辑器开始编排。"
            else "创建后可在任务详情中编辑 task.js。",
            compact = true
        )
    }
}
