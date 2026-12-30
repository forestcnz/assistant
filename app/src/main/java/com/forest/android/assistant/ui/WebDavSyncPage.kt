package com.forest.android.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.R
import com.forest.android.assistant.core.sync.SyncAction
import com.forest.android.assistant.core.sync.SyncEngine
import com.forest.android.assistant.core.sync.SyncPlan
import com.forest.android.assistant.core.sync.SyncResult
import com.forest.android.assistant.core.sync.SyncSettings
import com.forest.android.assistant.core.sync.SyncStateStore
import com.forest.android.assistant.core.sync.WebDavConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** WebDAV 数据同步页：手动配置、测试连接、扫描差异并确认后执行。 */
@Composable
fun WebDavSyncPage(onBack: () -> Unit, onSynced: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = remember { SyncSettings.load(context) }
    var serverUrl by rememberSaveable { mutableStateOf(saved.serverUrl) }
    var username by rememberSaveable { mutableStateOf(saved.username) }
    var secret by rememberSaveable { mutableStateOf(saved.pass) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var pendingPlan by remember { mutableStateOf<SyncPlan?>(null) }
    var showConfirm by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SyncResult?>(null) }
    var lastSyncAt by remember {
        mutableStateOf(runCatching {
            val normalized = SyncSettings.normalizeServerUrl(saved.serverUrl)
            SyncStateStore.load(context, normalized).lastSyncAt
        }.getOrDefault(0L))
    }

    val startTest: () -> Unit = {
        if (!busy) {
            busy = true
            status = null
            statusError = false
            val config = WebDavConfig(serverUrl, username, secret)
            scope.launch {
                try {
                    val normalized = withContext(Dispatchers.IO) {
                        val engine = SyncEngine(context, config)
                        engine.testConnection()
                        engine.serverUrl
                    }
                    serverUrl = normalized
                    SyncSettings.save(context, config.copy(serverUrl = normalized))
                    status = "连接成功"
                    statusError = false
                } catch (error: Exception) {
                    status = error.message ?: "连接失败"
                    statusError = true
                } finally {
                    busy = false
                }
            }
        }
    }

    val startScan: () -> Unit = {
        if (!busy) {
            busy = true
            status = "正在扫描两端数据…"
            statusError = false
            result = null
            val config = WebDavConfig(serverUrl, username, secret)
            scope.launch {
                try {
                    val outcome = withContext(Dispatchers.IO) {
                        val engine = SyncEngine(context, config)
                        val plan = engine.scan()
                        SyncSettings.save(context, config.copy(serverUrl = engine.serverUrl))
                        Triple(engine.serverUrl, plan, SyncStateStore.load(context, engine.serverUrl).lastSyncAt)
                    }
                    serverUrl = outcome.first
                    lastSyncAt = outcome.third
                    if (outcome.second.actionable.isEmpty()) {
                        status = "已是最新，无需同步"
                        statusError = false
                    } else {
                        status = null
                        pendingPlan = outcome.second
                        showConfirm = true
                    }
                } catch (error: Exception) {
                    status = error.message ?: "扫描失败"
                    statusError = true
                } finally {
                    busy = false
                }
            }
        }
    }

    DetailPage("WebDAV 数据同步", "手动触发 · 按修改时间比对", onBack, compact = true,
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { SecondaryAction("测试连接", enabled = !busy, onClick = startTest) }
                Box(Modifier.weight(1f)) { PrimaryAction(if (busy) "处理中…" else "开始同步", enabled = !busy, onClick = startScan) }
            }
        }) {
        ContentBlock("连接设置", compact = true) {
            DesignField(
                "WebDAV 目录地址", serverUrl, { serverUrl = it },
                hint = "例如 https://dav.jianguoyun.com/dav/雕雕助手/",
                compact = true
            )
            DesignField("用户名", username, { username = it }, compact = true)
            DesignField(
                "密码 / 应用密码", secret, { secret = it },
                compact = true,
                visualTransformation = PasswordVisualTransformation()
            )
            Text(
                "上次同步：${if (lastSyncAt > 0) formatSyncTime(lastSyncAt) else "尚未同步"}",
                fontSize = 12.sp, lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        InfoNotice(
            "只同步保存在文件里的数据：任务与素材、分组、顺序、定时、常用模板和代码片段；不包含应用设置和本机运行历史。",
            compact = true
        )
        status?.let { message ->
            InfoNotice(message, error = statusError, compact = true)
        }
        result?.let { syncResult ->
            ContentBlock("同步结果", compact = true) {
                Text(
                    "上传 ${syncResult.uploaded} 项 · 下载 ${syncResult.downloaded} 项 · " +
                        "删除本机 ${syncResult.deletedLocal} 项 · 删除远端 ${syncResult.deletedRemote} 项 · " +
                        "跳过 ${syncResult.skipped} 项",
                    fontSize = 12.sp, lineHeight = 18.sp
                )
                syncResult.errors.take(6).forEach { error ->
                    Text(
                        error, fontSize = 12.sp, lineHeight = 17.sp,
                        color = Color(AppPalette.ERROR)
                    )
                }
                if (syncResult.errors.size > 6) {
                    Text(
                        "另有 ${syncResult.errors.size - 6} 条失败信息，请重试同步查看",
                        fontSize = 12.sp, lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        InfoNotice(
            "同步由本页手动触发。两端同时修改时按修改时间取较新版本，并在确认页标出冲突；删除也会同步到另一端。执行前请停止正在运行的任务和录制。",
            warning = true, compact = true
        )
        ContentBlock("危险操作", compact = true) {
            DesignRow(
                "清空 WebDAV",
                "删除远端同步数据，不影响本机任务、素材与设置",
                R.drawable.ic_clear_tasks,
                !busy, compact = true,
                danger = true
            ) { showClearConfirm = true }
        }
    }

    if (showConfirm) {
        pendingPlan?.let { plan ->
            ConfirmActionSheet(
                title = "确认同步",
                message = syncPlanMessage(plan),
                confirmLabel = "开始同步",
                onDismiss = {
                    if (!busy) {
                        showConfirm = false
                        pendingPlan = null
                    }
                },
                onConfirm = {
                    showConfirm = false
                    pendingPlan = null
                    if (!busy) {
                        busy = true
                        status = "正在同步…"
                        statusError = false
                        val config = WebDavConfig(serverUrl, username, secret)
                        scope.launch {
                            try {
                                val outcome = withContext(Dispatchers.IO) {
                                    val engine = SyncEngine(context, config)
                                    val syncResult = engine.execute(plan)
                                    engine.serverUrl to Pair(
                                        syncResult,
                                        SyncStateStore.load(context, engine.serverUrl).lastSyncAt
                                    )
                                }
                                serverUrl = outcome.first
                                result = outcome.second.first
                                lastSyncAt = outcome.second.second
                                status = outcome.second.first.summary()
                                statusError = outcome.second.first.failed > 0
                                if (outcome.second.first.changed) onSynced()
                            } catch (error: Exception) {
                                status = error.message ?: "同步失败"
                                statusError = true
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
                danger = plan.deletesLocal > 0 || plan.deletesRemote > 0,
                busy = busy
            ) {
                SyncPlanItems(plan)
            }
        }
    }

    if (showClearConfirm) {
        ConfirmActionSheet(
            title = "清空 WebDAV 数据",
            message = "将删除当前 WebDAV 目录中的所有文件和文件夹，并清除本机同步记录。不会删除本机任务、素材或设置；下次同步时本机数据会重新上传到远端。",
            confirmLabel = "清空远端",
            onDismiss = { if (!busy) showClearConfirm = false },
            onConfirm = {
                if (!busy) {
                    showClearConfirm = false
                    busy = true
                    status = "正在清空远端…"
                    statusError = false
                    val config = WebDavConfig(serverUrl, username, secret)
                    scope.launch {
                        try {
                            val outcome = withContext(Dispatchers.IO) {
                                val engine = SyncEngine(context, config)
                                engine.serverUrl to engine.clearRemote()
                            }
                            serverUrl = outcome.first
                            SyncSettings.save(context, config.copy(serverUrl = outcome.first))
                            lastSyncAt = 0L
                            result = null
                            val clearResult = outcome.second
                            status = if (clearResult.errors.isEmpty()) {
                                if (clearResult.deleted > 0) "已清空远端 ${clearResult.deleted} 项，本机数据未修改"
                                else "远端目录已是空的，本机数据未修改"
                            } else {
                                buildString {
                                    append("已清空远端 ${clearResult.deleted} 项，${clearResult.errors.size} 项失败；本机数据未修改\n")
                                    clearResult.errors.take(5).forEach { append(it) }
                                }
                            }
                            statusError = clearResult.errors.isNotEmpty()
                        } catch (error: Exception) {
                            status = error.message ?: "清空失败"
                            statusError = true
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            danger = true,
            busy = busy
        ) {}
    }
}

@Composable
private fun SyncPlanItems(plan: SyncPlan) {
    val items = plan.actionable.sortedByDescending { it.conflict }
    val limit = 40
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.take(limit).forEach { item ->
            val label = when (item.action) {
                SyncAction.UPLOAD -> "上传"
                SyncAction.DOWNLOAD -> "下载"
                SyncAction.DELETE_LOCAL -> "删除本机"
                SyncAction.DELETE_REMOTE -> "删除远端"
                SyncAction.SKIP -> "跳过"
            }
            Text(
                buildString {
                    if (item.conflict) append("冲突 · ")
                    append(label).append(" · ").append(item.entity.displayName)
                    append("：").append(item.reason)
                },
                fontSize = 12.sp, lineHeight = 18.sp,
                color = if (item.conflict) Color(AppPalette.ERROR) else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (items.size > limit) {
            Text(
                "另有 ${items.size - limit} 项未在列表中显示",
                fontSize = 12.sp, lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun syncPlanMessage(plan: SyncPlan): String = buildString {
    append("将上传 ${plan.uploads} 项、下载 ${plan.downloads} 项")
    if (plan.deletesLocal > 0) append("、删除本机 ${plan.deletesLocal} 项")
    if (plan.deletesRemote > 0) append("、删除远端 ${plan.deletesRemote} 项")
    append("；跳过 ${plan.skipped} 项。")
    if (plan.conflicts.isNotEmpty()) {
        append("\n有 ${plan.conflicts.size} 项两侧都有修改，已按修改时间选择较新版本，请核对后再确认。")
    }
}

private fun formatSyncTime(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
