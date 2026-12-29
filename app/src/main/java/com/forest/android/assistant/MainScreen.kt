package com.forest.android.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.floaty.FloatyManager
import com.forest.android.assistant.core.task.TaskLoop
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.ui.AppBottomNavigation
import com.forest.android.assistant.ui.LiveRunnerDock
import com.forest.android.assistant.ui.StartupUpdateBanner
import com.forest.android.assistant.ui.main.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 主界面骨架：悬浮药丸导航（工作台 / 资源库 / 日志 / 我的）、无悬浮权限时的应用内运行浮岛与全局弹层入口。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainActivity.MainScreen() {
    val runState by ScriptRunner.state.collectAsState()
    val logs by ScriptRunner.logs.collectAsState()
    val launcherEnabled by ScriptRunner.launcherEnabled.collectAsState()
    val pageStates = rememberSaveableStateHolder()
    val updateState by appUpdate.state.collectAsState()
    val readyCount = listOf(a11yEnabled, overlayGranted, captureReady).count { it }
    val activeTaskName = runState.taskName
    // 有悬浮窗权限时统一由原生悬浮运行胶囊承载，避免与应用内浮岛同时出现。
    val showInAppRunnerDock = runState.running && activeTaskName != null &&
        !overlayGranted && !FloatyManager.isShowing()
    var elapsedSec by remember { mutableLongStateOf(0L) }

    // 仅在显示应用内运行浮岛时每 500ms 同步一次有效耗时，暂停时冻结。
    LaunchedEffect(showInAppRunnerDock, runState.paused, activeTaskName) {
        if (!showInAppRunnerDock) {
            elapsedSec = 0L
        } else {
            while (true) {
                elapsedSec = ScriptRunner.activeRunElapsedMs() / 1000L
                delay(500L)
            }
        }
    }

    // 任务副标题（描述/目标应用）：任务集合变化时后台读取一次，避免每秒轮询做文件 IO
    LaunchedEffect(tasks, taskMetadataVersion) {
        taskSubtitles = withContext(Dispatchers.IO) {
            tasks.associate { t ->
                val cfg = TaskManager.readConfig(this@MainScreen, t.name)
                val base = cfg.desc.ifBlank { cfg.target?.let { "目标：$it" } ?: "" }
                val repeated = if (cfg.loop.mode != TaskLoop.Mode.COUNT || cfg.loop.count > 1)
                    cfg.loop.describe() else ""
                t.name to listOf(base, repeated).filter { it.isNotBlank() }.joinToString(" · ")
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (showInAppRunnerDock && activeTaskName != null) {
                        val progress = if (runState.queueTotal > 1) {
                            "${runState.queueIndex}/${runState.queueTotal}"
                        } else null
                        LiveRunnerDock(
                            taskName = activeTaskName,
                            progress = progress,
                            paused = runState.paused,
                            elapsedSec = elapsedSec,
                            onOpenLogs = { mainTab = 2 },
                            onTogglePause = { ScriptRunner.togglePause() },
                            onStop = { ScriptRunner.stop() },
                            modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 2.dp)
                        )
                    }
                    AppBottomNavigation(
                        selected = mainTab,
                        permissionAttention = readyCount < 3
                    ) { mainTab = it }
                }
            }
        ) { padding ->
            // 内容在宽屏居中；各页面分别保存滚动位置。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxHeight()
                ) {
                    pageStates.SaveableStateProvider(mainTab) {
                        when (mainTab) {
                            0 -> TaskWorkspace(runState)
                            1 -> ResourceHubPage()
                            2 -> LogsTab(logs)
                            else -> SettingsTab(launcherEnabled, updateState)
                        }
                    }
                }
            }
        }
        StartupUpdateBanner(
            update = updateState.startupUpdatePrompt,
            onDismiss = appUpdate::dismissStartupPrompt,
            onOpen = { showAppUpdate = true },
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
    MainDialogHost()
}
