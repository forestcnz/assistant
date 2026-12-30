package com.forest.android.assistant.ui

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.R
import com.forest.android.assistant.core.update.AppUpdateModel
import com.forest.android.assistant.core.update.AppUpdateState
import com.forest.android.assistant.core.update.DownloadPhase

@Composable
internal fun AppUpdatePage(
    state: AppUpdateState,
    model: AppUpdateModel,
    onInstall: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val update = state.availableUpdate
    val phase = state.downloadPhase
    val downloading = phase == DownloadPhase.DOWNLOADING
    val interrupted = phase == DownloadPhase.INTERRUPTED
    val source = state.downloadSource ?: state.manifestSource
    val showProgress = downloading || interrupted
    val progress = if (showProgress) {
        (state.receivedBytes.toDouble() / state.downloadSizeBytes.coerceAtLeast(1L)).toFloat().coerceIn(0f, 1f)
    } else 0f
    val status = when {
        state.official == false -> "应用内更新适用于正式签名版本。"
        state.checking -> "正在检查…"
        state.notice != null -> state.notice
        phase == DownloadPhase.STARTING -> "正在准备下载…"
        downloading -> "正在下载 ${(progress * 100).toInt()}%"
        phase == DownloadPhase.VERIFYING -> "正在校验安装包…"
        phase == DownloadPhase.READY -> "下载完成，可以安装。"
        update != null -> "新版 ${update.tag} · ${Formatter.formatShortFileSize(context, update.sizeBytes)}"
        else -> ""
    }
    // 更新状态从设置卡片提升为独立页面，操作区随当前阶段切换。
    DetailPage(
        "应用更新",
        "保持轻快，持续进步",
        onBack,
        compact = true,
        footer = {
            if (state.official == true && !state.checking) when (phase) {
                DownloadPhase.IDLE -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) { SecondaryAction("检查更新") { model.check(manual = true) } }
                    if (update != null) Box(Modifier.weight(1f)) { PrimaryAction("下载更新", icon = R.drawable.ic_import, onClick = model::startDownload) }
                }
                DownloadPhase.DOWNLOADING -> SecondaryAction("取消下载", onClick = model::cancelDownload)
                DownloadPhase.INTERRUPTED -> PrimaryAction("立即重试", onClick = model::retryDownload)
                DownloadPhase.READY -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) { SecondaryAction("删除安装包", onClick = model::cancelDownload) }
                    Box(Modifier.weight(1f)) { PrimaryAction("立即安装", onClick = onInstall) }
                }
                else -> Unit
            }
        }
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ic_brand_mark), null, Modifier.size(64.dp))
            Text(
                "雕雕助手",
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)
            )
            StatusBadge("当前版本 ${state.currentVersion}")
        }
        WorkCard(Modifier.fillMaxWidth()) {
            DesignRow(
                title = "自动检查更新",
                description = "启动时及时发现正式版本更新",
                icon = R.drawable.ic_import,
                enabled = state.official == true,
                compact = true,
                trailing = {
                    AppPillSwitch(
                        checked = state.automatic,
                        enabled = state.official == true
                    ) { model.setAutomatic(it) }
                }
            ) {
                if (state.official == true) model.setAutomatic(!state.automatic)
            }
        }
        SectionLabel("版本状态", compact = true)
        ContentBlock(
            when {
                state.official == false -> "当前版本暂不支持应用内更新"
                state.checking -> "检查新版本"
                update != null -> "新版本 ${update.versionName}"
                else -> "已是最新版本"
            },
            compact = true,
            trailing = { source?.let { StatusBadge(it) } }
        ) {
            Text(
                status.ifBlank { "点击检查更新，获取最新正式版本。" },
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (state.checking || phase in listOf(DownloadPhase.STARTING, DownloadPhase.VERIFYING)) {
                Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
                }
            }
            if (showProgress) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(AppRoundedCornerShape(99.dp)),
                    color = Color(AppPalette.PRIMARY),
                    trackColor = Color(AppPalette.SURFACE_CONTAINER)
                )
                Text(
                    "${Formatter.formatShortFileSize(context, state.receivedBytes)} / ${Formatter.formatShortFileSize(context, state.downloadSizeBytes)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else update?.let {
                Text(
                    "完整安装包 ${Formatter.formatShortFileSize(context, it.sizeBytes)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (phase != DownloadPhase.IDLE) {
                val stage = when (phase) {
                    DownloadPhase.VERIFYING -> 1
                    DownloadPhase.READY -> 2
                    else -> 0
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("下载", "校验", "安装").forEachIndexed { index, label ->
                        val active = index <= stage
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.fillMaxWidth().height(4.dp)
                                    .clip(AppRoundedCornerShape(99.dp))
                                    .background(Color(if (active) AppPalette.PRIMARY else AppPalette.OUTLINE_VARIANT))
                            )
                            Text(
                                label,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = Color(if (active) AppPalette.PRIMARY else AppPalette.ON_SURFACE_VARIANT),
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }
            }
        }
        if (interrupted) InfoNotice("下载中断，可以重新下载。", warning = true, compact = true)
        else InfoNotice(
            if (state.official == false) "应用内更新仅适用于正式签名版本。"
            else "下载后会先校验安装包签名与完整性，再交给系统安装器。",
            compact = true
        )
    }
}
