package com.forest.android.assistant.ui.main

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.R
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.recording.RecordingService
import com.forest.android.assistant.core.task.ImageHistory
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape

/** 任务素材相关页面：素材列表、历史素材、预览与重命名。 */

/** 素材管理：列出任务 images/ 下的图片，支持预览、裁剪与整理。 */
@Composable
internal fun MainActivity.AssetsDialog(
    taskName: String, images: List<TaskManager.ImageInfo>, onDismiss: () -> Unit,
    onRefresh: () -> Unit, onImport: () -> Unit, onHistory: () -> Unit,
    onPreview: (TaskManager.ImageInfo) -> Unit
) {
    DetailPage(
        title = "素材管理",
        subtitle = taskName,
        onBack = onDismiss,
        compact = true,
        actions = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CompactActionPill("刷新", onClick = onRefresh, tone = PillTone.NEUTRAL)
                CompactActionPill("导入", onClick = onImport, tone = PillTone.PRIMARY)
            }
        }
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusBadge("${images.size} 张任务图片")
            Text(
                "轻触卡片查看详情",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (images.isEmpty()) {
            EmptyState("还没有任务图片", "导入按钮截图，或从屏幕中截取模板。", R.drawable.ic_tool_shot, "截取第一张模板") {
                captureTemplate(taskName)
            }
        } else {
            // 使用两列缩略图网格，图片信息放在卡片底部。
            images.chunked(2).forEach { rowImages ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowImages.forEach { info ->
                        Surface(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { onPreview(info) },
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(16.dp),
                            shadowElevation = 1.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column {
                                Box(
                                    Modifier.fillMaxWidth().height(108.dp)
                                        .checkerboardBackground().padding(10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AssetThumbnail(info.file, info.file.lastModified(), info.file.length(), Modifier.fillMaxSize())
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Column(Modifier.padding(10.dp)) {
                                    Text(
                                        info.file.name,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        info.dimensionText() + " · " + info.sizeText(),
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
                    if (rowImages.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        SectionLabel("素材工具", compact = true)
        WorkCard(Modifier.fillMaxWidth()) {
            // 仅保留历史素材入口。
            DesignRow("历史素材", "查看并恢复裁剪前保留的原图", R.drawable.ic_history, compact = true, onClick = onHistory)
        }
    }
}

/** 历史素材仅提供移回操作，不提供预览、裁剪、重命名或删除入口。 */
@Composable
internal fun MainActivity.AssetsHistoryDialog(
    entries: List<ImageHistory.Entry>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onMoveBack: (ImageHistory.Entry) -> Unit
) {
    DetailPage("历史素材", "裁剪前保留的原始图片", { if (!busy) onDismiss() }, compact = true) {
        InfoNotice("移回后恢复原文件名，并覆盖当前同名素材，移回前会再次确认。", warning = true, compact = true)
        if (busy) CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
        error?.let { InfoNotice(it, error = true, compact = true) }
        if (entries.isEmpty() && !busy && error == null) {
            EmptyState("暂无历史素材", "裁剪前的原图会保存在这里。", R.drawable.ic_clock)
        }
        if (entries.isNotEmpty()) {
            // 缩略图只用于识别历史版本，不额外提供会修改原图的操作。
            entries.groupBy { it.archivedAt.take(10) }.forEach { (date, versions) ->
                SectionLabel(date, compact = true, trailing = "${versions.size} 份归档")
                versions.forEach { entry ->
                    SectionCard {
                        Box(Modifier.fillMaxWidth().height(120.dp).checkerboardBackground().padding(12.dp)) {
                            AssetThumbnail(entry.file, entry.file.lastModified(), entry.file.length(), Modifier.fillMaxSize())
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.originalName,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    entry.archivedAt,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 3.dp)
                                )
                            }
                            CompactActionPill(
                                label = "移回素材",
                                enabled = !busy,
                                tone = PillTone.SOFT,
                                onClick = { onMoveBack(entry) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MainActivity.AssetPreviewDialog(
    info: TaskManager.ImageInfo,
    bitmap: android.graphics.Bitmap?,
    onCrop: () -> Unit,
    onDismiss: () -> Unit
) {
    // 图片详情使用紧凑间距，重点压缩文件信息与图片操作列表的纵向留白。
    DetailPage("图片详情", assetsTask ?: info.file.name, onDismiss, compact = true) {
        Surface(
            Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 220.dp),
            color = Color(AppPalette.SURFACE_CONTAINER),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            if (bitmap != null) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = info.file.name,
                    modifier = Modifier.fillMaxSize().checkerboardBackground().padding(12.dp),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "无法解码该图片，请检查文件是否有效。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        SectionLabel("文件信息", compact = true)
        SectionCard {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                KeyValueRow("文件名", info.file.name)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                KeyValueRow("尺寸", info.dimensionText())
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                KeyValueRow("格式 / 大小", info.file.extension.uppercase() + " / " + info.sizeText())
            }
        }
        SectionLabel("图片操作", compact = true)
        val busy = ScriptRunner.state.collectAsState().value.running || RecordingService.active
        WorkCard(Modifier.fillMaxWidth()) {
            DesignRow("裁剪图片", "原图将保存到历史素材", R.drawable.ic_tool_region,
                enabled = bitmap != null && !busy, compact = true, onClick = onCrop)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DesignRow("重命名图片", "预览并同步修改脚本引用", R.drawable.ic_code, enabled = !busy, compact = true) {
                renameAsset = info
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DesignRow("删除图片", "移除当前图片，无法撤销", R.drawable.ic_temp_trash,
                enabled = !busy, compact = true, danger = true) { deletingAsset = info }
        }
    }
}

/** 素材重命名对话框 */
@Composable
internal fun MainActivity.RenameAssetDialog(
    info: TaskManager.ImageInfo,
    name: String,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val valid = name.isNotBlank() && name !in listOf(".", "..") && name.none { it == '/' || it == '\\' || it.isISOControl() }
    DetailPage("重命名素材", info.file.name, onDismiss, compact = true, footer = {
        PrimaryAction("查看引用变更", valid && name != info.file.name, R.drawable.ic_arrow) { onConfirm(name.trim()) }
    }) {
        Box(
            Modifier.fillMaxWidth().height(160.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                .checkerboardBackground().padding(14.dp)
        ) {
            AssetThumbnail(info.file, info.file.lastModified(), info.file.length(), Modifier.fillMaxSize())
        }
        DesignField(
            "新文件名",
            name,
            onNameChange,
            "保留原扩展名，名称不能包含路径分隔符。",
            error = if (name.isNotEmpty() && !valid) "请输入合法的文件名" else null
        )
        InfoNotice("下一步会展示受影响的引用，确认后一起更新脚本；流程任务还会同步更新流程和草稿引用。", compact = true)
    }
}

/**
 * 素材重命名的脚本引用预览：只列出 task.js 中需要修改的行（旧 → 新）。
 * 无引用时仅提示「不会修改脚本」，确认后直接改名。
 */
@Composable
internal fun MainActivity.RenameRefPreviewDialog(
    preview: TaskManager.ImageRenamePreview,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val plan = preview.plan?.takeIf { it.hasChanges }
    DetailPage("确认引用变更", "重命名素材 · 第 2 步", onDismiss, compact = true, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { SecondaryAction("返回修改", onClick = onDismiss) }
            Box(Modifier.weight(1f)) { PrimaryAction("确认重命名", onClick = onConfirm) }
        }
    }) {
        InfoNotice(
            if (plan == null) "task.js 中没有引用「${preview.file.name}」，确认后不会修改脚本。"
            else "将更新 ${plan.replacementCount} 处脚本引用，涉及 ${plan.changedLineCount} 行。流程和草稿中的相应引用也会一起更新。",
            compact = true
        )
        SectionLabel("task.js", compact = true)
        Surface(color = Color(AppPalette.INVERSE_SURFACE), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (plan == null) {
                    Text("− ${preview.file.name}", color = Color(0xFFE3A59A), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Text("+ ${preview.newName}", color = Color(0xFFAFCFB9), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                } else plan.changes.forEach { change ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val count = if (change.replacements > 1) "（${change.replacements} 处）" else ""
                        Text("第 ${change.lineNumber} 行$count", color = Color(AppPalette.INVERSE_SUBTLE), fontSize = 12.sp)
                        Text("− ${change.before.trim()}", color = Color(0xFFE3A59A), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        Text("+ ${change.after.trim()}", color = Color(0xFFAFCFB9), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            }
        }
        ContentBlock("变更后", compact = true) {
            Text("图片使用新文件名，识别逻辑和素材内容保持不变。", fontSize = 13.sp, lineHeight = 20.sp)
        }
    }
}
