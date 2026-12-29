package com.forest.android.assistant.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.R
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.floaty.FloatyManager
import com.forest.android.assistant.core.image.ScreenCapture
import com.forest.android.assistant.core.market.DownloadSourcePreference
import com.forest.android.assistant.core.market.DownloadSourceSettings
import com.forest.android.assistant.core.task.TaskExecutionSettings
import com.forest.android.assistant.core.update.AppUpdateState
import com.forest.android.assistant.core.web.LanWebServer
import com.forest.android.assistant.core.web.LanWebService
import com.forest.android.assistant.core.web.LanWebState
import com.forest.android.assistant.openCaptureDialog
import com.forest.android.assistant.openFloatingTasks
import com.forest.android.assistant.reloadAfterWebDavSync
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AppToast as Toast

/** 「我的」应用设置页：顶置运行准备健康卡 + 清晰 4 组配置。 */

@Composable
internal fun MainActivity.SettingsTab(launcherEnabled: Boolean, update: AppUpdateState) {
    val webState by LanWebServer.state.collectAsState()
    var showWebEditor by remember { mutableStateOf(false) }
    var showWebDavSync by remember { mutableStateOf(false) }
    val readyCount = listOf(a11yEnabled, overlayGranted, captureReady).count { it }
    val allReady = readyCount == 3

    Column(Modifier.fillMaxSize()) {
        PageHeading("我的", "权限健康状态、悬浮控制与跨端协作", compact = true)
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 置顶运行准备健康卡
            Surface(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { showPermissionsPage = true },
                shape = RoundedCornerShape(20.dp),
                color = Color(AppPalette.INVERSE_SURFACE),
                shadowElevation = 6.dp
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        Modifier.size(48.dp)
                            .border(
                                3.dp,
                                if (allReady) Color(0xFF88C0A8) else Color(AppPalette.INVERSE_ACCENT),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "$readyCount/3",
                            color = if (allReady) Color(0xFFC7DFD2) else Color(AppPalette.INVERSE_ACCENT),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (allReady) "运行准备一切就绪" else "有 ${3 - readyCount} 项能力待开启",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "点击管理无障碍、悬浮窗与截屏通道",
                            color = Color(AppPalette.INVERSE_SUBTLE),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    CompositionLocalProvider(LocalContentColor provides Color(AppPalette.INVERSE_ON_SURFACE)) {
                        AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(16.dp))
                    }
                }
            }

            SectionLabel("悬浮控制", compact = true)
            WorkCard(Modifier.fillMaxWidth()) {
                val toggle: () -> Unit = {
                    if (!overlayGranted) FloatyManager.requestOverlayPermission(this@SettingsTab)
                    else ScriptRunner.toggleLauncher(this@SettingsTab)
                }
                DesignRow(
                    "显示悬浮球",
                    "在其他应用中快速启动任务",
                    R.drawable.ic_floaty,
                    compact = true,
                    trailing = {
                        Switch(
                            checked = launcherEnabled,
                            onCheckedChange = { toggle() },
                            modifier = Modifier.scale(0.84f),
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = Color(AppPalette.PRIMARY),
                                checkedThumbColor = Color.White,
                                uncheckedTrackColor = Color(AppPalette.SURFACE_CONTAINER),
                                uncheckedThumbColor = Color.White
                            )
                        )
                    },
                    onClick = toggle
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AutoSnapRow()
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DesignRow("打开悬浮任务面板", "查看任务队列及快捷工具", R.drawable.ic_nav_tasks, compact = true) {
                    openFloatingTasks()
                }
            }

            SectionLabel("执行与识别", compact = true)
            WorkCard(Modifier.fillMaxWidth()) {
                TaskQueueIntervalRow()
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DesignRow(
                    "截屏通道设置",
                    ScreenCapture.mode(this@SettingsTab).label + " · 点击更换并测试",
                    R.drawable.ic_tool_shot,
                    compact = true
                ) { openCaptureDialog() }
            }

            SectionLabel("协作与同步", compact = true)
            WorkCard(Modifier.fillMaxWidth()) {
                DesignRow(
                    "局域网 Web 编辑",
                    if (webState.running) "服务运行中 · ${webState.url.orEmpty()}"
                    else "通过其他设备的浏览器编辑脚本和流程",
                    R.drawable.ic_code,
                    compact = true
                ) { showWebEditor = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DesignRow(
                    "WebDAV 数据同步",
                    "手动触发 · 按修改时间比对任务、素材与配置",
                    R.drawable.ic_export,
                    compact = true
                ) { showWebDavSync = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DataSourceRow()
            }

            SectionLabel("关于与更新", compact = true)
            WorkCard(Modifier.fillMaxWidth()) {
                DesignRow(
                    "应用更新",
                    "当前版本 ${update.currentVersion}",
                    R.drawable.ic_import,
                    compact = true,
                    trailing = if (update.availableUpdate != null) ({ StatusBadge("有新版本", warning = true) }) else null
                ) { showAppUpdate = true }
            }

            Text(
                "雕雕助手 · 把时间留给更喜欢的事",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp)
            )
        }
    }

    if (showWebEditor) {
        LanWebDialog(
            state = webState,
            onStart = { LanWebService.start(this@SettingsTab) },
            onStop = { LanWebService.stop(this@SettingsTab) },
            onCopy = { url ->
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("局域网编辑地址", url))
                Toast.makeText(this@SettingsTab, "地址已复制", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showWebEditor = false }
        )
    }
    if (showWebDavSync) {
        WebDavSyncPage(
            onBack = { showWebDavSync = false },
            onSynced = { reloadAfterWebDavSync() }
        )
    }
}

@Composable
private fun MainActivity.LanWebDialog(
    state: LanWebState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit
) {
    LanEditorPage(state, onDismiss, onStart, onStop, onCopy)
}

@Composable
private fun MainActivity.DataSourceRow() {
    var preference by remember { mutableStateOf(DownloadSourceSettings.selected(this)) }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    DesignRow(
        "数据源",
        "应用更新与脚本市场 · 当前 ${preference.label}",
        R.drawable.ic_import,
        compact = true,
        trailing = { StatusBadge(preference.label) }
    ) { showSheet = true }
    if (showSheet) {
        ActionSheet("数据源", onDismiss = { showSheet = false }) {
            Text(
                "选择应用更新与脚本市场使用的数据源",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            DownloadSourcePreference.entries.forEachIndexed { index, option ->
                ChoiceCard(option.label, option.description, selected = preference == option, compact = true) {
                    DownloadSourceSettings.setSelected(this@DataSourceRow, option)
                    preference = option
                    showSheet = false
                    appUpdate.refreshForDataSourceChange()
                    Toast.makeText(this@DataSourceRow, "数据源已切换为 ${option.label}", Toast.LENGTH_SHORT).show()
                }
                if (index < DownloadSourcePreference.entries.lastIndex) Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun MainActivity.AutoSnapRow() {
    var autoSnap by remember { mutableStateOf(FloatyManager.isAutoSnapEnabled(this@AutoSnapRow)) }
    val apply: (Boolean) -> Unit = { next ->
        autoSnap = next
        FloatyManager.setAutoSnapEnabled(this@AutoSnapRow, next)
    }
    DesignRow(
        "自动贴边",
        "拖动后吸附到屏幕左右边缘",
        R.drawable.ic_tool_point,
        compact = true,
        trailing = {
            Switch(
                checked = autoSnap,
                onCheckedChange = apply,
                modifier = Modifier.scale(0.84f),
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Color(AppPalette.PRIMARY),
                    checkedThumbColor = Color.White,
                    uncheckedTrackColor = Color(AppPalette.SURFACE_CONTAINER),
                    uncheckedThumbColor = Color.White
                )
            )
        }
    ) { apply(!autoSnap) }
}

@Composable
private fun MainActivity.TaskQueueIntervalRow() {
    var intervalSec by remember { mutableStateOf(TaskExecutionSettings.queueIntervalSec(this@TaskQueueIntervalRow)) }
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var intervalValue by rememberSaveable { mutableStateOf(intervalSec.toString()) }
    DesignRow(
        "多任务执行间隔",
        if (intervalSec == 0) "0 秒 · 完成后立即执行下一个任务" else "$intervalSec 秒 · 两个任务之间等待",
        R.drawable.ic_clock,
        compact = true
    ) {
        intervalValue = intervalSec.toString()
        showDialog = true
    }
    if (showDialog) {
        QueueIntervalPage(intervalValue, { intervalValue = it }, { showDialog = false }) { seconds ->
            TaskExecutionSettings.setQueueIntervalSec(this@TaskQueueIntervalRow, seconds)
            intervalSec = seconds
            showDialog = false
            Toast.makeText(this@TaskQueueIntervalRow, "多任务执行间隔已保存：$seconds 秒", Toast.LENGTH_SHORT).show()
        }
    }
}
