package com.forest.android.assistant.core.runner

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 运行日志落盘与异常退出记录。
 *
 * 运行日志原来只保存在内存的 StateFlow 中，进程被系统回收/OOM 后日志页会变成空白，
 * 无法判断最后一次执行到了哪里。这里把日志同步追加到 files/logs/run.log：
 * - 每次写入后 flush，进程被杀时最多丢失当前一行；
 * - 单文件超过 1MB 时轮转到 run.log.1，避免无限增长；
 * - 应用启动时读取末尾日志回填日志页，并检查上次任务是否正常结束；
 * - 注册默认未捕获异常处理器，Java 崩溃时额外写入 crash.log（含堆内存信息）。
 *
 * 注意：native 崩溃不会经过默认异常处理器，但 run.log 的最后一条记录和
 * “上次任务未正常结束”标记仍能帮助定位。日志写入失败只降级到 logcat，不影响任务。
 */
object RunLog {

    private const val TAG = "ScriptJs"
    private const val DIR_NAME = "logs"
    private const val RUN_FILE = "run.log"
    private const val CRASH_FILE = "crash.log"
    private const val MAX_RUN_BYTES = 1024L * 1024L
    private const val PREFS_NAME = "run_state"
    private const val KEY_ACTIVE = "active"
    private const val KEY_TASK = "task"
    private const val KEY_STARTED_AT = "started_at"

    data class Entry(val time: String, val level: Char, val msg: String)

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    @Volatile
    private var appContext: Context? = null
    private var writer: BufferedWriter? = null
    private var writerFile: File? = null
    private var lastMemoryWarningAt = 0L

    /** 应用启动时初始化：安装崩溃处理器并记录上下文 */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            recordCrash(thread, error)
            // 保留系统/其他库原有的处理行为（通常会结束进程）
            previous?.uncaughtException(thread, error)
        }
    }

    /** 追加一行运行日志；写入失败只记 logcat */
    fun append(level: Char, msg: String) {
        val context = appContext ?: return
        synchronized(lock) {
            try {
                val file = runFile(context)
                if (file.length() >= MAX_RUN_BYTES) rotate(file)
                val out = ensureWriter(file) ?: return
                out.write(formatLine(level, msg))
                out.newLine()
                out.flush()
            } catch (e: Exception) {
                Log.w(TAG, "写运行日志失败: ${e.message}")
            }
        }
    }

    /** 读取最近日志，用于应用启动后回填日志页 */
    fun recent(limit: Int): List<Entry> {
        val context = appContext ?: return emptyList()
        val file = runFile(context)
        if (!file.isFile) return emptyList()
        return try {
            file.useLines { lines ->
                lines.filter { it.isNotBlank() }
                    .toList()
                    .takeLast(limit.coerceAtLeast(1))
                    .mapNotNull(::parseLine)
            }
        } catch (e: Exception) {
            Log.w(TAG, "读取运行日志失败: ${e.message}")
            emptyList()
        }
    }

    /** 清空日志页时同步清空落盘文件 */
    fun clear() {
        val context = appContext ?: return
        synchronized(lock) {
            closeWriter()
            runFile(context).delete()
            File(runFile(context).parentFile, "$RUN_FILE.1").delete()
        }
    }

    /** 任务开始时写运行标记；进程被杀后下次启动可通过标记判断异常结束 */
    fun beginRun(context: Context, taskName: String) {
        try {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ACTIVE, true)
                .putString(KEY_TASK, taskName)
                .putLong(KEY_STARTED_AT, System.currentTimeMillis())
                .commit()
        } catch (e: Exception) {
            Log.w(TAG, "写运行标记失败: ${e.message}")
        }
    }

    /** 任务正常结束时清除运行标记 */
    fun endRun(context: Context) {
        try {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ACTIVE, false)
                .remove(KEY_TASK)
                .remove(KEY_STARTED_AT)
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "清除运行标记失败: ${e.message}")
        }
    }

    /**
     * 上次运行标记仍未清除，说明进程在任务中途被回收/崩溃。
     * 返回提示文本并清除标记；没有异常则返回 null。
     */
    fun consumeUncleanExit(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return null
        val task = prefs.getString(KEY_TASK, null)?.takeIf { it.isNotBlank() } ?: "未知任务"
        val startedAt = prefs.getLong(KEY_STARTED_AT, 0L)
        prefs.edit()
            .putBoolean(KEY_ACTIVE, false)
            .remove(KEY_TASK)
            .remove(KEY_STARTED_AT)
            .apply()
        val whenText = if (startedAt > 0L) formatTimestamp(startedAt) else "未知时间"
        return "上次任务「$task」未正常结束（开始于 $whenText）。" +
                "常见原因是系统回收进程或内存不足，详情见 files/logs/run.log"
    }

    /** 系统内存压力日志：同一分钟内只记一条，避免刷屏 */
    fun memoryWarning(level: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastMemoryWarningAt < 60_000L) return
        lastMemoryWarningAt = now
        append('W', "系统内存压力: trimLevel=$level ${memorySummary()}")
    }

    /**
     * 运行心跳：定期写入任务存活时间、堆内存和图片句柄占用。
     * 进程被系统强杀时没有崩溃日志，最后一条心跳能说明它坚持了多久、死在什么内存水平。
     */
    fun heartbeat(taskName: String, elapsedMs: Long, imageCount: Int, imageBytes: Long, foreground: Boolean) {
        val elapsedSec = (elapsedMs / 1000L).coerceAtLeast(0L)
        val imageMb = imageBytes / (1024L * 1024L)
        append(
            'I',
            "运行心跳: 任务=$taskName 已运行=${elapsedSec}s ${memorySummary()} " +
                    "图片=${imageCount}张/${imageMb}MB 保活服务=${if (foreground) "运行中" else "未运行"}"
        )
    }

    /** 崩溃时写入 crash.log，并附带当前堆内存信息 */
    private fun recordCrash(thread: Thread, error: Throwable) {
        val context = appContext ?: return
        val text = buildString {
            appendLine("===== ${formatTimestamp(System.currentTimeMillis())} =====")
            appendLine("thread=${thread.name}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine(memorySummary())
            appendLine(Log.getStackTraceString(error))
            appendLine()
        }
        try {
            synchronized(lock) {
                crashFile(context).appendText(text)
            }
        } catch (e: Exception) {
            Log.w(TAG, "写崩溃日志失败: ${e.message}")
        }
        append('E', "进程崩溃: ${error.javaClass.simpleName}: ${error.message}")
    }

    private fun memorySummary(): String {
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
        val totalMb = runtime.totalMemory() / (1024L * 1024L)
        val maxMb = runtime.maxMemory() / (1024L * 1024L)
        val nativeMb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
        } else {
            0L
        }
        val memoryClass = appContext
            ?.getSystemService(ActivityManager::class.java)
            ?.memoryClass ?: 0
        return "heap=${usedMb}/${maxMb}MB (total=${totalMb}MB) native=${nativeMb}MB memoryClass=${memoryClass}MB"
    }

    private fun formatLine(level: Char, msg: String): String {
        val safe = msg.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
        return "${formatTimestamp(System.currentTimeMillis())}\t$level\t$safe"
    }

    /** SimpleDateFormat 非线程安全：日志线程和崩溃处理器可能并发调用 */
    private fun formatTimestamp(timeMillis: Long): String =
        synchronized(timeFormat) { timeFormat.format(Date(timeMillis)) }

    private fun parseLine(line: String): Entry? {
        val parts = line.split('\t', limit = 3)
        if (parts.size < 3) return null
        val level = parts[1].firstOrNull() ?: 'I'
        return Entry(parts[0], level, parts[2])
    }

    private fun runFile(context: Context): File = File(logDir(context), RUN_FILE)

    private fun crashFile(context: Context): File = File(logDir(context), CRASH_FILE)

    private fun logDir(context: Context): File =
        File(context.filesDir, DIR_NAME).apply { mkdirs() }

    private fun ensureWriter(file: File): BufferedWriter? {
        val current = writer
        if (current != null && writerFile == file) return current
        closeWriter()
        return try {
            BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8)).also {
                writer = it
                writerFile = file
            }
        } catch (e: Exception) {
            Log.w(TAG, "打开运行日志失败: ${e.message}")
            null
        }
    }

    private fun closeWriter() {
        try {
            writer?.flush()
            writer?.close()
        } catch (_: Exception) {
        } finally {
            writer = null
            writerFile = null
        }
    }

    private fun rotate(file: File) {
        closeWriter()
        try {
            val backup = File(file.parentFile, "$RUN_FILE.1")
            backup.delete()
            file.renameTo(backup)
        } catch (e: Exception) {
            Log.w(TAG, "轮转运行日志失败: ${e.message}")
        }
    }
}
