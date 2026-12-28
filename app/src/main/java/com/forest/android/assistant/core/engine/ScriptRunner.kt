package com.forest.android.assistant.core.engine

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.forest.android.assistant.ui.AppToast as Toast
import com.forest.android.assistant.core.floaty.ConsoleOverlay
import com.forest.android.assistant.core.gesture.AccessibilityGuard
import com.forest.android.assistant.core.gesture.GestureClient
import com.forest.android.assistant.core.floaty.FloatyManager
import com.forest.android.assistant.core.floaty.PickerOverlay
import com.forest.android.assistant.core.image.ImageApi
import com.forest.android.assistant.core.image.ScreenCapture
import com.forest.android.assistant.core.runner.RunLog
import com.forest.android.assistant.core.runner.ScriptForegroundService
import com.forest.android.assistant.core.runner.ScriptWakeLock
import com.forest.android.assistant.core.task.RunHistory
import com.forest.android.assistant.core.task.TaskExecutionSettings
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.core.task.TaskZip
import com.forest.android.assistant.core.task.TaskLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 脚本运行器：串联 任务脚本 → 引擎执行 → 悬浮控制条（状态/停止）→ 运行日志。
 * 是宿主 UI 与 ScriptEngine 之间的唯一入口，对应设计 docs/README.md 第 2 章「总体架构」。
 */
object ScriptRunner {

    data class LogEntry(val time: String, val level: Char, val msg: String, val id: Long)

    data class RunState(
        val taskName: String? = null,
        val running: Boolean = false,
        /** 队列执行进度（1-based）；0 = 单任务运行或空闲 */
        val queueIndex: Int = 0,
        /** 队列任务总数；1 = 单任务运行 */
        val queueTotal: Int = 0,
        /** 剩余任务与真实循环进度用于悬浮运行控制，不从日志猜测。 */
        val remainingTasks: List<String> = emptyList(),
        val round: Long = 0,
        val roundTotal: Long? = null,
        val waitingUntilElapsed: Long = 0,
        val waitingForTask: String? = null,
        val waitingForRound: Boolean = false,
        val paused: Boolean = false
    )

    private val _state = MutableStateFlow(RunState())
    val state: StateFlow<RunState> = _state.asStateFlow()

    /** 本次运行开始时间（0 = 空闲）；供悬浮窗/控制台显示计时 */
    @Volatile
    var runStartedAt: Long = 0L
        private set

    private val _logs = MutableStateFlow(emptyList<LogEntry>())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()
    private val logSnapshotBuffer = BoundedLogSnapshot<LogEntry>(MAX_LOGS)

    /** 最近一次运行错误的位置（供编辑器定位） */
    data class LastError(
        val taskName: String,
        val line: Int,
        val column: Int,
        val message: String
    )

    private val _lastError = MutableStateFlow<LastError?>(null)
    val lastError: StateFlow<LastError?> = _lastError.asStateFlow()

    private val _flowNode = MutableStateFlow<String?>(null)
    val flowNode: StateFlow<String?> = _flowNode.asStateFlow()

    fun setFlowNode(id: String) { _flowNode.value = id }

    /** 任务选择悬浮球是否启用（运行期自动收起，结束后恢复） */
    private val _launcherEnabled = MutableStateFlow(false)
    val launcherEnabled: StateFlow<Boolean> = _launcherEnabled.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    private const val SCREENSHOT_OVERLAY_IDLE_MS = 300L
    private const val SCREENSHOT_OVERLAY_MAX_HIDDEN_MS = 450L
    /** 运行心跳间隔：进程被强杀后，最后一条心跳能说明存活时长与当时的内存水平 */
    private const val RUN_HEARTBEAT_MS = 30_000L
    private data class HiddenCaptureOverlays(
        val context: Context,
        val launcher: Boolean,
        val console: Boolean,
        val hiddenAt: Long
    )
    // Main-thread only. The run bar stays visible; only idle controls and the console are hidden.
    private var hiddenCaptureOverlays: HiddenCaptureOverlays? = null
    private val restoreCaptureOverlaysRunnable = Runnable { restoreCaptureOverlaysNow() }

    private var job: Job? = null
    @Volatile private var runStopRequested: AtomicBoolean? = null
    @Volatile private var activePauseController: PauseController? = null
    @Volatile private var taskStartedLogicalMs: Long = 0L
    private var appContext: Context? = null

    /** 当前任务扣除暂停耗时后的有效运行时长（ms）。 */
    fun activeRunElapsedMs(): Long =
        (activePauseController?.activeElapsedMs(taskStartedLogicalMs) ?: 0L).coerceAtLeast(0L)

    /** 进程重启后是否已从落盘日志回填日志页（只做一次） */
    private var logsRestored = false

    /** 用户是否已请求停止；流程的异常兜底据此避免停止后又被重跑。 */
    internal fun isStopRequested(): Boolean = runStopRequested?.get() == true

    /** 日志去重：同内容 500ms 内只保留一条 */
    private val lastLogLock = Any()
    private var lastLogMsg: String? = null
    private var lastLogAt = 0L
    private var nextLogId = 0L

    init {
        // 悬浮条[停止]按钮 → 中断脚本
        FloatyManager.onStopClicked = { stop() }
        // 悬浮条[暂停/继续]按钮 → 切换运行态
        FloatyManager.onPauseToggleClicked = { togglePause() }
        // 悬浮球面板选任务 → 按点选顺序依次运行（只选一个即普通运行）
        FloatyManager.onTasksSelected = { names -> appContext?.let { runQueue(it, names) } }
        // 悬浮球面板的[关闭悬浮窗]入口已移除；停止、隐藏及开关意愿统一由应用设置处理。
        // 任务列表来源（悬浮球每次展开时实时读取）
        FloatyManager.taskProvider = {
            appContext?.let { TaskManager.listTasks(it).map { t -> t.name } } ?: emptyList()
        }
        FloatyManager.taskGroupProvider = {
            appContext?.let { com.forest.android.assistant.core.task.TaskGroups.list(it) } ?: emptyList()
        }
        // 手势降级到 Root input 兜底时写运行日志
        GestureClient.onFallback = { msg -> addLog('W', msg) }
        // 坐标拾取/取色结果 → 写运行日志（代码已复制到剪贴板）
        PickerOverlay.onPicked = { code -> addLog('I', "拾取结果（已复制）: $code") }
        // 框选截图保存结果 → 写运行日志（包含完整路径）
        PickerOverlay.onScreenshotSaved = { location -> addLog('I', "截图已保存: $location") }
        // 悬浮控制台日志源（级别着色 + 自动滚底由控制台自身处理）
        var lastConsoleSnapshot: List<LogEntry>? = null
        var consoleLines = emptyList<ConsoleOverlay.ConsoleLine>()
        ConsoleOverlay.logProvider = {
            val snapshot = _logs.value
            if (snapshot !== lastConsoleSnapshot) {
                consoleLines = snapshot.map { ConsoleOverlay.ConsoleLine(it.time, it.level, it.msg, it.id) }
                lastConsoleSnapshot = snapshot
            }
            consoleLines
        }
        ConsoleOverlay.onClear = { clearLogs() }
        // 控制台底部运行态条：任务名 + 有效运行时长 + 暂停状态；[停止]/[暂停] 与悬浮条等价
        ConsoleOverlay.runningInfo = {
            val st = _state.value
            val taskName = st.taskName
            if (st.running && taskName != null) taskName to runStartedAt else null
        }
        ConsoleOverlay.runningStatus = {
            val st = _state.value
            val taskName = st.taskName
            if (st.running && taskName != null) {
                ConsoleOverlay.RunningStatus(
                    taskName = taskName,
                    elapsedMs = activeRunElapsedMs(),
                    paused = st.paused,
                    progress = if (st.queueTotal > 1) "${st.queueIndex}/${st.queueTotal}" else null
                )
            } else null
        }
        ConsoleOverlay.onStop = { stop() }
        ConsoleOverlay.onTogglePause = { togglePause() }
        // 控制台底部队列进度（如「2/3」）；单任务运行返回 null
        ConsoleOverlay.runningProgress = {
            val st = _state.value
            if (st.running && st.queueTotal > 1) "${st.queueIndex}/${st.queueTotal}" else null
        }
    }

    /** 供宿主/打包等模块写入运行日志 */
    fun appendLog(msg: String, level: Char = 'I') {
        addLog(level, msg)
    }

    /** 清空运行日志 */
    fun clearLogs() {
        synchronized(lastLogLock) {
            _logs.value = emptyList()
            lastLogMsg = null
            lastLogAt = 0
            RunLog.clear()
        }
    }

    /** 绑定应用上下文（App 启动时调用，供悬浮球回调使用） */
    fun attach(context: Context) {
        appContext = context.applicationContext
        // 进程被系统回收后，日志页原本只剩空白；这里回填上一次落盘的日志，
        // 让用户至少能看到任务卡在哪一步。只回填一次，避免定时 Worker 反复触发。
        if (!logsRestored) {
            logsRestored = true
            val restored = RunLog.recent(MAX_LOGS)
            if (_logs.value.isEmpty() && restored.isNotEmpty()) {
                _logs.value = restored.map { entry ->
                    LogEntry(entry.time, entry.level, entry.msg, ++nextLogId)
                }
            }
        }
    }

    /** 开关任务选择悬浮球（需悬浮窗权限）；开关结果持久化，下次启动按用户意愿决定是否自动显示 */
    fun toggleLauncher(context: Context): Boolean {
        val app = context.applicationContext
        appContext = app
        if (_launcherEnabled.value) {
            _launcherEnabled.value = false
            FloatyManager.setEnabledByUser(app, false)
            FloatyManager.hideLauncher()
            addLog('I', "悬浮球已隐藏（下次启动不再自动显示，可在「设置」页重新开启）")
        } else {
            if (!FloatyManager.showLauncher(app)) {
                addLog('W', "悬浮球显示失败：请先授权悬浮窗权限")
                return false
            }
            _launcherEnabled.value = true
            FloatyManager.setEnabledByUser(app, true)
            addLog('I', "悬浮球已开启：点击展开任务列表")
        }
        return true
    }

    /**
     * 自动恢复悬浮球（应用启动 / 回到前台时调用）：
     * 已授权且用户未主动隐藏时自动显示，实现「默认开启悬浮窗」。
     * @return 当前是否显示中
     */
    fun ensureLauncher(context: Context): Boolean {
        val app = context.applicationContext
        appContext = app
        if (!FloatyManager.hasOverlayPermission(app)) {
            _launcherEnabled.value = false
            FloatyManager.hideLauncher(app)
            return false
        }
        if (!FloatyManager.isEnabledByUser(app)) {
            _launcherEnabled.value = false
            FloatyManager.hideLauncher(app)
            return false
        }
        val wasShowing = FloatyManager.isLauncherShowing()
        val ok = FloatyManager.showLauncher(app)
        if (ok) {
            _launcherEnabled.value = true
            if (!wasShowing) addLog('I', "悬浮球已自动显示（默认开启，可拖动贴边）")
        } else {
            _launcherEnabled.value = false
        }
        return ok
    }

    /** 运行任务（异步）：重复运行被忽略 */
    fun run(context: Context, taskName: String) {
        runQueue(context, listOf(taskName))
    }

    /**
     * 顺序运行多个任务（异步）：按列表顺序逐个执行，重复运行被忽略。
     * 悬浮球面板多选任务时走这里；任一任务出错或被停止即中止剩余任务。
     */
    fun runQueue(context: Context, taskNames: List<String>) {
        if (_state.value.running) return
        val queue = normalizeQueue(taskNames)
        if (queue.isEmpty()) return
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            runSequenceAndWait(context, queue)
        }
    }

    /** 队列规范化：去空、去重，保留点选顺序（同名任务只执行一次） */
    private fun normalizeQueue(taskNames: List<String>): List<String> =
        taskNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /**
     * 运行任务并等待结束（定时任务 Worker 也复用本方法）。
     * @param source 触发来源（手动/定时任务），写入日志便于区分
     * @return 是否正常执行（未运行/读取失败返回 false）
     */
    suspend fun runAndWait(context: Context, taskName: String, source: String = "手动"): Boolean =
        runSequenceAndWait(context, listOf(taskName), source)

    /**
     * 顺序执行任务队列并等待全部结束（单任务 [runAndWait] 是 queue.size == 1 的特例）。
     * 队列共用一份停止标志与协程 Job：停止按钮会中断当前任务并结束整个队列；
     * 运行态（悬浮条/控制台/保活服务/StateFlow）由本方法统一维护，
     * 单个任务只负责更新「当前任务 + 队列进度」。
     */
    suspend fun runSequenceAndWait(
        context: Context,
        taskNames: List<String>,
        source: String = "手动"
    ): Boolean {
        val queue = normalizeQueue(taskNames)
        if (queue.isEmpty()) return false
        if (com.forest.android.assistant.core.recording.RecordingService.active) {
            addLog('W', "正在录制操作，请完成录制后再运行任务: ${queue.first()}")
            return false
        }
        // 临时脚本正在使用悬浮层并注入点击，避免同时运行普通任务造成手势与悬浮窗冲突
        if (com.forest.android.assistant.core.floaty.TempScriptOverlay.isActive()) {
            addLog('W', "临时脚本正在使用中，请先退出后再运行任务: ${queue.first()}")
            return false
        }
        if (_state.value.running) {
            addLog('W', "已有任务在运行，跳过: ${queue.first()}")
            return false
        }
        val app = context.applicationContext
        appContext = app
        val runJob = coroutineContext[Job]       // 供悬浮条/界面停止按钮取消整个队列
        val stopRequested = AtomicBoolean(false)
        val controller = PauseController()
        job = runJob
        runStopRequested = stopRequested
        activePauseController = controller
        taskStartedLogicalMs = controller.logicalNowMs()
        _state.value = RunState(queue.first(), true, 1, queue.size, remainingTasks = queue.drop(1))
        val queueMode = queue.size > 1
        if (queueMode) addLog('I', "▶ 顺序执行 ${queue.size} 个任务：${queue.joinToString(" → ")}")
        var executed = false
        // 运行标记用于区分“正常结束”和“进程被系统回收”；唤醒锁保证息屏后定时器继续走。
        RunLog.beginRun(app, queue.joinToString(" → "))
        ScriptWakeLock.acquire(app)
        try {
            // 每次启动队列时读取设置，运行中的队列保持同一间隔。
            val queueIntervalSec = TaskExecutionSettings.queueIntervalSec(app)
            for ((index, taskName) in queue.withIndex()) {
                if (stopRequested.get() || runJob?.isCancelled == true) break
                val result = runSingleTask(
                    app, taskName, source, stopRequested, controller,
                    index + 1, queue.size, queue.drop(index + 1)
                )
                executed = executed || result != TaskResult.SKIPPED
                // 出错/被停止：中止队列，剩下的任务不再执行
                if (result == TaskResult.FAILED || result == TaskResult.STOPPED) {
                    val remaining = queue.drop(index + 1)
                    if (remaining.isNotEmpty()) {
                        addLog('W', "队列中止，未执行：${remaining.joinToString("、")}")
                    }
                    break
                }
                // 只在任务正常完成且还有下一项时等待；协程取消或暂停可立即打断/冻结间隔。
                if (result == TaskResult.DONE && index < queue.lastIndex && queueIntervalSec > 0) {
                    addLog('I', "任务间隔：等待 $queueIntervalSec 秒后执行「${queue[index + 1]}」")
                    _state.value = _state.value.copy(waitingUntilElapsed = SystemClock.elapsedRealtime() + queueIntervalSec * 1000L,
                        waitingForTask = queue[index + 1], waitingForRound = false)
                    controller.delayActive(queueIntervalSec * 1000L)
                }
            }
        } finally {
            // 先释放 CPU 锁并清除异常运行标记，再回到主线程收尾。
            controller.stop()
            ScriptWakeLock.release()
            RunLog.endRun(app)
            // 停止会取消协程：清理与状态复位必须全部放在 NonCancellable 块内，
            // 否则 withContext 之后（协程已取消）的语句不会执行，UI 会卡在运行中
            withContext(NonCancellable + Dispatchers.Main) {
                restoreCaptureOverlaysNow()
                // 回到空闲态；用户没开启悬浮控件时直接隐藏，不留残留
                FloatyManager.clearRunning(app)
                if (!_launcherEnabled.value) FloatyManager.hideLauncher()
                _state.value = RunState(null, running = false)
                runStopRequested = null
                activePauseController = null
                taskStartedLogicalMs = 0L
                job = null
                runStartedAt = 0L
                // 以下清理同样必须在 NonCancellable 内：停止任务时协程已取消，
                // 写在外面的语句不会执行（曾导致保活服务/通知栏残留）
                ScriptAdapter.clear()
                ScriptForegroundService.stop(app)
            }
        }
        return executed
    }

    /** 队列中单个任务的执行结果（决定队列是否继续） */
    private enum class TaskResult {
        /** 未执行（脚本读取失败），队列继续下一个 */
        SKIPPED,

        /** 正常结束 / exit() / 到达设定时长，队列继续 */
        DONE,

        /** 脚本出错，队列中止 */
        FAILED,

        /** 被停止，队列中止 */
        STOPPED
    }

    /**
     * 执行队列中的单个任务（脚本 + 循环设置 + 运行历史）。
     * 全局运行态（悬浮条/保活服务/StateFlow）由队列层维护，
     * 这里只更新当前任务与队列进度，以免任务间出现「空闲态」闪烁。
     */
    private suspend fun runSingleTask(
        app: Context,
        taskName: String,
        source: String,
        stopRequested: AtomicBoolean,
        controller: PauseController,
        queueIndex: Int,
        queueTotal: Int,
        remainingTasks: List<String>
    ): TaskResult {
        val script = try {
            com.forest.android.assistant.core.flow.FlowCompiler.prepare(app, taskName)
            TaskManager.scriptFile(app, taskName).readText()
        } catch (e: Exception) {
            addLog('E', "读取脚本失败: ${e.message}")
            return TaskResult.SKIPPED
        }
        val config = TaskManager.readConfig(app, taskName)

        val startedAt = System.currentTimeMillis()
        val startedLogical = controller.logicalNowMs()
        taskStartedLogicalMs = startedLogical
        runStartedAt = startedAt                 // 悬浮窗/控制台据此显示运行计时
        var lastOutcome: ScriptEngine.RunOutcome? = null
        val runJob = coroutineContext[Job]       // 队列协程 Job（停止会取消它）
        val timedOut = AtomicBoolean(false)
        var timerJob: Job? = null
        val loop = config.loop
        _state.value = RunState(
            taskName = taskName,
            running = true,
            queueIndex = queueIndex,
            queueTotal = queueTotal,
            remainingTasks = remainingTasks,
            roundTotal = if (loop.mode == TaskLoop.Mode.COUNT) loop.count.toLong() else null,
            paused = controller.isPaused()
        )
        val sourceTag = if (source != "手动") "（$source）" else ""
        val isScheduled = source != "手动"
        // 队列模式给每条日志加序号前缀，便于看懂当前进度
        val queueTag = if (queueTotal > 1) "[$queueIndex/$queueTotal] " else ""
        _lastError.value = null
        _flowNode.value = null
        addLog('I', "▶ ${queueTag}启动任务: $taskName$sourceTag" +
            if (loop.mode != TaskLoop.Mode.COUNT || loop.count > 1) "（${loop.describe()}）" else "")

        // 运行心跳：只落盘不刷 UI，下次启动可在日志页看到进程坚持到哪一刻、内存涨到多少
        val heartbeatJob = CoroutineScope(coroutineContext + Dispatchers.Default).launch {
            while (true) {
                delay(RUN_HEARTBEAT_MS)
                if (controller.isPaused()) continue
                RunLog.heartbeat(
                    taskName = taskName,
                    elapsedMs = controller.activeElapsedMs(startedLogical),
                    imageCount = ImageApi.imageCount(),
                    imageBytes = ImageApi.imageBytes(),
                    foreground = ScriptForegroundService.running
                )
            }
        }

        try {
            // 按时长运行使用独立计时协程，暂停期间冻结剩余时长，到点中断当前 JS。
            if (loop.mode == TaskLoop.Mode.DURATION) {
                timerJob = CoroutineScope(coroutineContext + Dispatchers.Default).launch {
                    controller.delayActive(loop.durationSec * 1000L, waitOutTrailingPause = false)
                    if (!stopRequested.get() && !controller.isStopped()) {
                        timedOut.set(true)
                        addLog('I', "已达到设定执行时间：${loop.durationSec} 秒")
                        ScriptEngine.cancel()
                    }
                }
            }
            if (isScheduled) preflightCapabilities(app)
            // 分辨率适配：注入真机尺寸并清空上次运行残留的设计基准
            ScriptAdapter.clear()
            screenSize(app)?.let { (w, h) -> ScriptAdapter.setRealSize(w, h) }
            // config.json 的 designSize：按基准分辨率自动换算坐标（脚本内仍可调 adapter 覆盖）
            if (config.hasDesignSize()) {
                ScriptAdapter.setDesignSize(config.designWidth, config.designHeight)
                addLog(
                    'I',
                    "已应用基准分辨率 ${config.designWidth}×${config.designHeight}（坐标按此编写，运行时自动换算）"
                )
            }
            // 运行期保活：常驻前台服务（低优先级通知 + 状态自检 + 通知栏暂停/停止）
            ScriptForegroundService.update(app, taskName, paused = controller.isPaused())
            withContext(Dispatchers.Main) {
                // 悬浮控件进入运行态，在屏幕左下角显示任务名、队列进度、暂停与停止按钮。
                FloatyManager.setRunning(
                    app,
                    taskName,
                    if (queueTotal > 1) "$queueIndex/$queueTotal" else null,
                    paused = controller.isPaused()
                )
            }

            var iteration = 0L
            while (loop.shouldStartNext(iteration, controller.activeElapsedMs(startedLogical))) {
                controller.awaitResumed()
                if (stopRequested.get() || controller.isStopped() || runJob?.isCancelled == true) break
                iteration++
                _state.value = _state.value.copy(round = iteration, waitingUntilElapsed = 0, waitingForTask = null, waitingForRound = false)
                val label = if (loop.mode == TaskLoop.Mode.COUNT) "$iteration/${loop.count}" else "$iteration"
                val repeated = loop.mode != TaskLoop.Mode.COUNT || loop.count > 1
                if (repeated) addLog('I', "第 $label 次执行")

                // 目标应用：每次循环前确保其在前台（config.json 的 target）
                config.target?.let { launchTarget(app, it) }

                val outcome = ScriptEngine.execute(env(taskName, isScheduled), script, controller) { timedOut.get() }
                lastOutcome = outcome

                val summary = when (outcome.kind) {
                    ScriptEngine.OutcomeKind.FINISHED -> "任务完成 ✓"
                    ScriptEngine.OutcomeKind.EXITED -> "任务退出（exit()）"
                    ScriptEngine.OutcomeKind.STOPPED -> if (timedOut.get() && !stopRequested.get()) "执行时间已到" else "任务已停止"
                    ScriptEngine.OutcomeKind.ERROR -> "任务出错: ${outcome.message}"
                }
                addLog(
                    when (outcome.kind) {
                        ScriptEngine.OutcomeKind.ERROR -> 'E'
                        ScriptEngine.OutcomeKind.STOPPED -> if (timedOut.get() && !stopRequested.get()) 'I' else 'W'
                        else -> 'I'
                    },
                    if (repeated) "第 $label 次 — $summary" else "■ $taskName — $summary"
                )

                // 出错/停止/已达次数或时长则结束循环
                if (outcome.kind == ScriptEngine.OutcomeKind.ERROR ||
                    outcome.kind == ScriptEngine.OutcomeKind.STOPPED ||
                    !loop.shouldStartNext(iteration, controller.activeElapsedMs(startedLogical))
                ) break

                if (loop.intervalSec > 0) {
                    addLog('D', "等待 ${loop.intervalSec}s 后进入下一次循环")
                    val waitMs = loop.nextDelayMs(controller.activeElapsedMs(startedLogical))
                    _state.value = _state.value.copy(waitingUntilElapsed = SystemClock.elapsedRealtime() + waitMs,
                        waitingForTask = taskName, waitingForRound = true)
                    controller.delayActive(waitMs)
                }
            }
        } finally {
            heartbeatJob.cancel()
            _flowNode.value = null
            timerJob?.cancel()
            // 运行历史：有效耗时 / 退出原因 / 异常堆栈（文件 IO 非挂起，取消后仍会执行）
            val durationMs = controller.activeElapsedMs(startedLogical)
            val result = lastOutcome
            val reachedTimeLimit = timedOut.get() && !stopRequested.get()
            val historyOutcome = when {
                result?.kind == ScriptEngine.OutcomeKind.ERROR -> RunHistory.Outcome.ERROR
                stopRequested.get() || (!reachedTimeLimit && (runJob?.isCancelled == true || result == null ||
                    result.kind == ScriptEngine.OutcomeKind.STOPPED)) -> RunHistory.Outcome.STOPPED
                result?.kind == ScriptEngine.OutcomeKind.EXITED -> RunHistory.Outcome.EXITED
                else -> RunHistory.Outcome.FINISHED
            }
            if (historyOutcome == RunHistory.Outcome.ERROR) {
                result?.let { r ->
                    val line = r.errorLine
                    if (line != null) {
                        _lastError.value = LastError(taskName, line, r.errorColumn ?: 1, r.message ?: "脚本出错")
                    }
                }
            }
            RunHistory.append(
                context = app,
                taskName = taskName,
                outcome = historyOutcome,
                durationMs = durationMs,
                source = source,
                message = if (reachedTimeLimit && historyOutcome == RunHistory.Outcome.FINISHED)
                    "已达到设定执行时间" else result?.message,
                stack = result?.stack
            )
            addLog(
                'I',
                "本次耗时 " + (if (durationMs < 1000) durationMs.toString() + "ms" else "%.1fs".format(durationMs / 1000.0)) +
                        "（" + historyOutcome.label + "，已记入运行历史）"
            )
        }
        // 队列根据结果决定是否继续：到达设定时长视为正常结束，继续执行后续任务
        return when {
            stopRequested.get() || runJob?.isCancelled == true -> TaskResult.STOPPED
            lastOutcome?.kind == ScriptEngine.OutcomeKind.ERROR -> TaskResult.FAILED
            lastOutcome?.kind == ScriptEngine.OutcomeKind.STOPPED && !timedOut.get() -> TaskResult.STOPPED
            else -> TaskResult.DONE
        }
    }

    /**
     * 定时任务到点运行前的能力预置：
     * 1) 无障碍未开启 → 记录指引并尝试自动打开无障碍设置页（后台可能被系统拦截）；
     * 2) 无截屏能力（未授权录屏且无 Root 静默通道）→ 记录指引，
     *    脚本内 requestScreenCapture() 会直接返回 false，据此跳过找图/找色步骤。
     */
    private fun preflightCapabilities(context: Context) {
        if (!GestureClient.available()) {
            addLog('W', "前置检查：无障碍服务未开启，坐标操作不可用；正在尝试打开无障碍设置页…")
            val opened = AccessibilityGuard.openAccessibilitySettings(context)
            addLog(
                'W',
                if (opened) "若设置页未出现在前台（后台启动受限），请手动开启：设置 → 无障碍 → JS脚本执行器"
                else "打开无障碍设置失败，请手动开启：设置 → 无障碍 → JS脚本执行器"
            )
        } else {
            addLog('I', "前置检查：无障碍服务已就绪")
        }

        if (ScreenCapture.activeChannel(context) == null) {
            addLog('W', "前置检查：尚未选择截屏方式，请先在设置页手动选择")
            addLog('W', "未选择前无法截屏，请跳过找图/找色步骤")
        } else if (!ScreenCapture.captureAvailable(context)) {
            addLog('W', "前置检查：所选截屏方式未就绪，请检查权限或手动更换")
            addLog('W', "脚本内 requestScreenCapture() 将直接返回 false，请跳过找图/找色步骤")
        } else {
            addLog('I', "前置检查：截屏能力就绪")
        }
    }

    /** 真机屏幕尺寸（像素），用于分辨率适配换算 */
    private fun screenSize(context: Context): Pair<Int, Int>? = try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val wm = context.getSystemService(android.view.WindowManager::class.java)
            val bounds = wm.currentWindowMetrics.bounds
            Pair(bounds.width(), bounds.height())
        } else {
            @Suppress("DEPRECATION")
            val dm = context.resources.displayMetrics
            Pair(dm.widthPixels, dm.heightPixels)
        }
    } catch (e: Exception) {
        null
    }

    /** 按 config.json 的 target 拉起目标应用（运行前置条件） */
    private fun launchTarget(context: Context, pkg: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            addLog('W', "未找到目标应用: $pkg")
            return
        }
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            addLog('I', "拉起目标应用: $pkg")
        } catch (e: Exception) {
            addLog('W', "拉起目标应用失败: ${e.message}")
        }
    }

    /** 暂停当前运行任务：冻结逻辑时钟与检查点、释放 CPU 唤醒锁，并同步悬浮条/控制台/通知栏。 */
    fun pause(reason: String = "", showToast: Boolean = false) {
        val controller = activePauseController ?: return
        val snapshot = _state.value
        val name = snapshot.taskName ?: return
        if (!snapshot.running || !controller.pause()) return
        _state.update { if (it.running) it.copy(paused = true) else it }
        ScriptWakeLock.release()
        val message = reason.trim()
        addLog('I', if (message.isNotEmpty()) "⏸ 任务已暂停: $name — $message" else "⏸ 任务已暂停: $name")
        val progress = if (snapshot.queueTotal > 1) "${snapshot.queueIndex}/${snapshot.queueTotal}" else null
        mainHandler.post {
            restoreCaptureOverlaysNow()
            appContext?.let { app ->
                if (_state.value.running && _state.value.paused) {
                    if (showToast) Toast.makeText(app, message.ifEmpty { "任务已暂停" }, Toast.LENGTH_SHORT).show()
                    FloatyManager.setRunning(app, name, progress, paused = true)
                    ScriptForegroundService.update(app, name, paused = true)
                }
            }
        }
    }

    /** 继续当前已暂停的任务。 */
    fun resume() {
        val controller = activePauseController ?: return
        val snapshot = _state.value
        val name = snapshot.taskName ?: return
        if (!snapshot.running || !controller.resume()) return
        appContext?.let(ScriptWakeLock::acquire)
        _state.update { if (it.running) it.copy(paused = false) else it }
        addLog('I', "▶ 任务已继续: $name")
        val progress = if (snapshot.queueTotal > 1) "${snapshot.queueIndex}/${snapshot.queueTotal}" else null
        mainHandler.post {
            appContext?.let { app ->
                if (_state.value.running && !_state.value.paused) {
                    FloatyManager.setRunning(app, name, progress, paused = false)
                    ScriptForegroundService.update(app, name, paused = false)
                }
            }
        }
    }

    /** 切换当前任务的暂停/继续状态。 */
    fun togglePause() {
        if (_state.value.paused) resume() else pause()
    }

    /**
     * 停止当前任务（悬浮条停止按钮 / 悬浮球面板 / UI 停止按钮共用）。
     * 队列执行时与队列共享同一份停止标志与 Job，因此会中断当前任务并结束整个队列。
     */
    fun stop() {
        val name = _state.value.taskName ?: return
        addLog('I', "停止任务: $name")
        // 先置停止标志并唤醒暂停等待：暂停态也能立即退出
        runStopRequested?.set(true)
        activePauseController?.stop()
        ScriptEngine.cancel()
        // 再取消引擎协程：打断 evaluate/await 等挂起点（quickjs-kt 也会据此中断求值）
        job?.cancel()
    }

    /**
     * 通知栏「隐藏悬浮球」等外部入口关闭悬浮球后调用（floaty 模块不依赖 engine，
     * 由 Service 反向通知同步开关状态，避免「设置」页开关显示与实际不符）。
     */
    fun onLauncherHiddenByUser() {
        _launcherEnabled.value = false
    }

    /** 引擎回调环境：日志进运行面板 + logcat；Toast/设置跳转切主线程 */
    private fun env(taskName: String, isScheduled: Boolean = false): ScriptEngine.ScriptEnv {
        val app = appContext
        return ScriptEngine.ScriptEnv(
            scriptPath = app?.let { TaskManager.scriptFile(it, taskName).absolutePath } ?: "task.js",
            onLog = { level, msg -> addLog(level, msg) },
            onToast = { msg ->
                mainHandler.post {
                    appContext?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
                }
            },
            openAccessibilitySettings = {
                mainHandler.post {
                    app?.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            },
            requestScreenCapture = {
                // 定时任务在后台运行：系统限制后台弹授权窗，直接降级并给出指引，
                // 避免脚本阻塞等待一个不会出现的弹窗（脚本据此跳过找图/找色步骤）
                if (isScheduled && (app == null || !ScreenCapture.captureAvailable(app))) {
                    addLog('W', "截屏不可用：定时任务在后台无法弹出录屏授权窗，已跳过申请")
                    addLog('W', "请先在应用内选择截屏方式并完成所需授权；脚本请跳过找图/找色步骤")
                    false
                } else {
                    val ok = ScreenCapture.requestBlocking()
                    if (ok) addLog('I', "截屏授权成功") else addLog('W', "截屏授权失败或被取消")
                    ok
                }
            },
            screenCaptureReady = { app?.let(ScreenCapture::captureAvailable) ?: false },
            captureScreen = { captureScreenForScript(app) },
            captureScreenFresh = { captureScreenForScript(app, fresh = true) },
            restrictImagePaths = app != null && TaskZip.marketSource(TaskManager.taskDir(app, taskName)) != null,
            onPauseRequested = { reason, showToast -> pause(reason, showToast) }
        )
    }

    /**
     * 截图期间保留运行条及停止按钮；临时隐藏空闲悬浮球和控制台。
     * [fresh] 为 true 时要求一帧晚于当前时刻的新画面（找图未命中且截屏帧过期时重试用），
     * 超时会让 ScreenCapture 重挂 surface 自愈，避免继续拿到旧帧。
     */
    internal fun captureScreenForScript(
        context: Context?,
        fresh: Boolean = false,
        capture: (Long) -> android.graphics.Bitmap? = { after ->
            ScreenCapture.capture(newerThanUptimeMs = after)
        }
    ): android.graphics.Bitmap? {
        if (context == null) {
            return if ((!FloatyManager.isLauncherShowing() || FloatyManager.isShowing()) &&
                !ConsoleOverlay.isShowing())
                capture(0) else null
        }
        var hiddenAt = 0L
        var prepared = false
        val onMain = runOnMainBlocking {
            val now = SystemClock.uptimeMillis()
            val existing = hiddenCaptureOverlays
            if (existing != null && now - existing.hiddenAt >= SCREENSHOT_OVERLAY_MAX_HIDDEN_MS) {
                restoreCaptureOverlaysNow()
            }
            val stillHidden = hiddenCaptureOverlays
            if (stillHidden != null) {
                mainHandler.removeCallbacks(restoreCaptureOverlaysRunnable)
                hiddenAt = stillHidden.hiddenAt
                prepared = true
            } else {
                val launcher = FloatyManager.isLauncherShowing() && !FloatyManager.isShowing()
                val console = ConsoleOverlay.isShowing()
                if (!launcher && !console) {
                    prepared = true
                } else {
                    val launcherHidden = !launcher || FloatyManager.hideLauncherForScreenshot()
                    val consoleHidden = !console || ConsoleOverlay.hideForScreenshot()
                    if (launcherHidden && consoleHidden) {
                        hiddenAt = SystemClock.uptimeMillis()
                        hiddenCaptureOverlays = HiddenCaptureOverlays(context, launcher, console, hiddenAt)
                        prepared = true
                    } else {
                        if (launcherHidden && launcher) FloatyManager.restoreLauncherAfterScreenshot()
                        if (consoleHidden && console) ConsoleOverlay.restoreAfterScreenshot()
                    }
                }
            }
        }
        if (!onMain || !prepared) return null

        return try {
            if (hiddenAt == 0L) capture(if (fresh) SystemClock.uptimeMillis() else 0)
            else {
                // 维持原有等待：首次确保窗口已从合成画面消失，后续给目标界面更新留时间。
                Thread.sleep(100)
                // fresh 必须用当前时刻做时间戳，否则缓存里的旧帧仍会通过时间过滤
                capture(if (fresh) SystemClock.uptimeMillis() else hiddenAt)
            }
        } finally {
            if (hiddenAt != 0L) mainHandler.post {
                mainHandler.removeCallbacks(restoreCaptureOverlaysRunnable)
                val remaining = SCREENSHOT_OVERLAY_MAX_HIDDEN_MS -
                    (SystemClock.uptimeMillis() - hiddenAt)
                mainHandler.postDelayed(
                    restoreCaptureOverlaysRunnable,
                    minOf(SCREENSHOT_OVERLAY_IDLE_MS, remaining.coerceAtLeast(0L))
                )
            }
        }
    }

    /** 主线程调用；运行结束时立即恢复，普通截图则由空闲定时器恢复。 */
    private fun restoreCaptureOverlaysNow() {
        mainHandler.removeCallbacks(restoreCaptureOverlaysRunnable)
        val hidden = hiddenCaptureOverlays ?: return
        hiddenCaptureOverlays = null
        if (hidden.launcher) {
            if (_state.value.running) {
                if (!FloatyManager.restoreLauncherAfterScreenshot()) {
                    FloatyManager.showLauncher(hidden.context)
                }
            } else if (!_state.value.running) {
                FloatyManager.hideLauncher(hidden.context, stopKeepAlive = false)
            }
        }
        if (hidden.console && ConsoleOverlay.isShowing() && !ConsoleOverlay.restoreAfterScreenshot()) {
            ConsoleOverlay.show(hidden.context)
        }
    }

    private fun runOnMainBlocking(action: () -> Unit): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return try {
                action()
                true
            } catch (_: Exception) {
                false
            }
        }
        val completed = CountDownLatch(1)
        var succeeded = true
        if (!mainHandler.post {
                try {
                    action()
                } catch (_: Exception) {
                    succeeded = false
                } finally {
                    completed.countDown()
                }
            }) return false
        return try {
            completed.await(2, TimeUnit.SECONDS) && succeeded
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /** 追加一条运行日志：StateFlow（UI 面板）+ logcat（调试）；同内容短时间重复会自动折叠 */
    private fun addLog(level: Char, msg: String) {
        val now = System.currentTimeMillis()
        synchronized(lastLogLock) {
            if (msg == lastLogMsg && now - lastLogAt < 500) return
            lastLogMsg = msg
            lastLogAt = now
            val entry = LogEntry(timeFormat.format(Date(now)), level, msg, ++nextLogId)
            _logs.update { list -> logSnapshotBuffer.append(list, entry) }
        }
        Log.println(
            when (level) {
                'E' -> Log.ERROR
                'W' -> Log.WARN
                'D' -> Log.DEBUG
                else -> Log.INFO
            },
            "ScriptJs", msg
        )
        // 同步落盘：进程被 OOM/系统杀死后，日志页仍能在下次启动时回填
        RunLog.append(level, msg)
    }

    private const val MAX_LOGS = 300
}
