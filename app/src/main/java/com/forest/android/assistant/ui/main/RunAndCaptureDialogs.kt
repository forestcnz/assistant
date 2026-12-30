package com.forest.android.assistant.ui.main

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.R
import com.forest.android.assistant.core.gesture.AccessibilityGuard
import com.forest.android.assistant.core.image.ScreenCapture
import com.forest.android.assistant.core.task.RunHistory
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.editHistoryError
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape

/** 运行结果、保活指引与截屏通道设置等系统能力相关页面。 */

/** 保活指引：降低无障碍服务被系统回收的概率（各厂商后台限制差异较大） */
@Composable
internal fun MainActivity.KeepAliveDialog(onDismiss: () -> Unit, onOpenAppSettings: () -> Unit) {
    KeepAlivePage(onDismiss, onOpenAppSettings) { AccessibilityGuard.openAccessibilitySettings(this@KeepAliveDialog) }
}

/** 运行历史对话框：时间 / 耗时 / 退出原因 / 异常信息与堆栈 */
@Composable
internal fun MainActivity.RunHistoryDialog(
    taskName: String,
    entries: List<RunHistory.Entry>,
    onDismiss: () -> Unit,
    onClear: () -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<RunHistory.Entry?>(null) }
    DetailPage(
        title = "运行历史",
        subtitle = taskName,
        onBack = onDismiss,
        compact = true,
        actions = {
            CompactActionPill(
                label = "清空",
                enabled = entries.isNotEmpty(),
                tone = PillTone.DANGER,
                onClick = { confirmClear = true }
            )
        }
    ) {
        if (entries.isEmpty()) {
            EmptyState("暂无运行记录", "执行任务后，可以在这里查看结果与耗时。", R.drawable.ic_tool_log)
        } else {
            SectionLabel("最近 ${entries.size} 次运行", compact = true, trailing = "轻触查看详情")
            Column(Modifier.fillMaxWidth()) {
                entries.forEachIndexed { index, entry ->
                    val error = entry.outcome == RunHistory.Outcome.ERROR
                    val stopped = entry.outcome == RunHistory.Outcome.STOPPED
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        // 左侧时间线：圆点 + 自适应高度连接线。
                        Column(
                            Modifier.width(18.dp).fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                Modifier.padding(top = 4.dp).size(10.dp).background(
                                    when {
                                        error -> Color(AppPalette.ERROR)
                                        stopped -> Color(AppPalette.TERTIARY)
                                        else -> Color(AppPalette.SUCCESS)
                                    },
                                    CircleShape
                                )
                            )
                            if (index < entries.lastIndex) {
                                Box(
                                    Modifier.padding(top = 4.dp)
                                        .width(1.5.dp)
                                        .weight(1f)
                                        .background(MaterialTheme.colorScheme.outlineVariant)
                                )
                            }
                        }
                        Column(Modifier.weight(1f).padding(start = 10.dp, bottom = 14.dp)) {
                            Text(
                                "${entry.time} · ${entry.source}",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { selected = entry },
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 1.dp,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            entry.outcome.label,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        StatusBadge(entry.durationText(), warning = stopped, error = error)
                                    }
                                    entry.message?.let {
                                        Text(
                                            it,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp,
                                            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (error) {
                                        entry.stack?.let {
                                            Surface(
                                                color = Color(AppPalette.INVERSE_SURFACE),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text(
                                                    it.lineSequence().take(4).joinToString("\n"),
                                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 12.sp,
                                                    lineHeight = 17.sp,
                                                    color = Color(0xFFF0B6B6)
                                                )
                                            }
                                        }
                                        Box(Modifier.padding(top = 2.dp)) {
                                            CompactActionPill(
                                                label = "打开脚本并定位",
                                                tone = PillTone.SOFT,
                                                onClick = { editHistoryError(taskName, entry) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    selected?.let { entry ->
        RunResultPage(
            taskName,
            entry,
            onBack = { selected = null },
            onEdit = { editHistoryError(taskName, entry) },
            onAssets = {
                // 先退出现有结果浮层，再打开素材页，保证页面位于可操作的最上层。
                selected = null
                onDismiss()
                assetsTask = taskName
                assets = TaskManager.imageInfos(this, taskName)
            }
        )
    }
    if (confirmClear) {
        ConfirmActionSheet(
            "清空运行历史？",
            "将删除「$taskName」的全部运行记录，脚本和素材会保留。",
            "清空历史",
            onDismiss = { confirmClear = false },
            danger = true,
            onConfirm = { confirmClear = false; onClear() }
        )
    }
}

/** 必须手动选择并确认，不提供自动模式或自动切换。 */
@Composable
internal fun MainActivity.CaptureChannelDialog(onDismiss: () -> Unit, onSelect: (ScreenCapture.Mode) -> Unit) {
    val result = captureTestResult
    if (captureModeTesting || result != null) {
        DetailPage(
            "截屏测试",
            selectedCaptureMode.label,
            { if (!captureModeTesting) captureTestResult = null },
            compact = true,
            footer = {
                if (!captureModeTesting) {
                    if (result?.success == true) PrimaryAction("完成", icon = R.drawable.ic_check, onClick = onDismiss)
                    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) { SecondaryAction("更换方式") { captureTestResult = null; captureModeError = null } }
                        Box(Modifier.weight(1f)) { PrimaryAction("重试测试") { onSelect(selectedCaptureMode) } }
                    }
                }
            }
        ) {
            if (captureModeTesting) {
                Column(Modifier.fillMaxWidth().padding(top = 45.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
                    Text("正在截取测试画面", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp))
                    Text(
                        "系统授权方式可能弹出授权提示，请稍候。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            } else if (result?.success == true) {
                EmptyState("截屏通道已就绪", "已成功获取测试画面，新设置已保存。", R.drawable.ic_check)
                ContentBlock("测试画面", compact = true) {
                    KeyValueRow("所选通道", selectedCaptureMode.label)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    KeyValueRow("画面尺寸", "${result.width} × ${result.height} px")
                }
            } else {
                EmptyState("这次测试未通过", "未获取到有效画面。原有设置仍保留，可以重新授权或选择其他方式。", R.drawable.ic_tool_shot)
                InfoNotice(result?.message ?: "截屏测试失败，请重试。", error = true, compact = true)
            }
        }
        return
    }
    DetailPage(
        if (captureModeTesting) "正在测试截屏" else if (captureModeError != null) "截屏测试失败" else "截屏方式",
        "更换截屏能力并测试",
        { if (!captureModeTesting) onDismiss() },
        compact = true,
        footer = {
            PrimaryAction(
                if (captureModeTesting) "正在测试…" else if (captureModeError != null) "重试测试" else "确认选择并测试",
                enabled = selectedCaptureMode != ScreenCapture.Mode.UNSELECTED && !captureModeTesting
            ) { onSelect(selectedCaptureMode) }
        }
    ) {
        InfoNotice("当前设置：${ScreenCapture.mode(this@CaptureChannelDialog).label}。更换方式将在测试成功后保存。", compact = true)
        if (captureModeTesting) {
            WorkCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
                    Text("正在截取测试画面", style = MaterialTheme.typography.titleMedium)
                    Text("系统授权方式可能会弹出授权提示，请稍候。", style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            captureModeError?.let {
                EmptyState("截屏测试未通过", it + "\n原有设置仍然保留，可重试或更换方式。", R.drawable.ic_tool_shot)
            }
            SectionLabel("选择通道", compact = true)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(ScreenCapture.Mode.MEDIAPROJECTION, ScreenCapture.Mode.ROOT).forEach { mode ->
                    ChoiceCard(
                        mode.label,
                        if (mode == ScreenCapture.Mode.ROOT) "需要设备已授予超级用户权限。" else "通过系统弹窗授权，可用于找图和 OCR。",
                        selectedCaptureMode == mode,
                        icon = if (mode == ScreenCapture.Mode.ROOT) R.drawable.ic_nav_permissions else R.drawable.ic_phone
                    ) {
                        selectedCaptureMode = mode
                        captureModeError = null
                    }
                }
            }
            ContentBlock("为什么需要测试？", compact = true) {
                Text(
                    "确认当前设备能够获取画面后，再用于找图、找色和 OCR。测试失败会保留原设置。",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "仅使用你选择的方式，不会自动切换到另一种截屏方式。",
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
