package com.forest.android.assistant.core.runner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.gesture.GestureClient
import com.forest.android.assistant.core.image.ScreenCapture

/**
 * 脚本运行期保活前台服务（设计 docs/README.md 第 4.6 节「调度与稳定性」）。
 *
 * 职责：
 * - 任务运行期间以前台服务常驻，降低被系统回收的概率，保证长时脚本/找图轮询不中断；
 * - 低优先级常驻通知展示「任务名 + 无障碍/截屏状态自检结果」，并提供「停止」动作
 *   （通知栏即可停止脚本，与悬浮条停止等价）；
 * - 任务结束后自动 `stopSelf`（由 [ScriptRunner] 在清理阶段调用 [stop]）。
 *
 * 说明：前台服务不能阻止厂商级后台清理，配合「保活指引」中的电池优化白名单等设置效果更好。
 */
class ScriptForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Log.i(TAG, "收到通知栏停止请求")
                ScriptRunner.stop()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                Log.i(TAG, "收到通知栏暂停请求")
                ScriptRunner.pause()
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                Log.i(TAG, "收到通知栏继续请求")
                ScriptRunner.resume()
                return START_NOT_STICKY
            }
        }
        val taskName = intent?.getStringExtra(EXTRA_TASK) ?: ScriptRunner.state.value.taskName ?: "任务"
        val paused = if (intent?.hasExtra(EXTRA_PAUSED) == true) {
            intent.getBooleanExtra(EXTRA_PAUSED, false)
        } else {
            ScriptRunner.state.value.paused
        }
        startForegroundCompat(taskName, paused)
        return START_NOT_STICKY
    }

    private fun startForegroundCompat(taskName: String, paused: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        // Android 8.0+ 才有通知渠道，低版本走 NotificationCompat 的兼容路径
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "脚本运行状态",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "脚本运行期间的保活通知" }
            )
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        else
            0
        val firstStart = !running
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(taskName, paused), type)
            running = true
            if (firstStart) {
                Log.i(TAG, "脚本保活前台服务已启动: $taskName")
                RunLog.append('I', "保活前台服务已启动: $taskName")
            }
        } catch (e: Exception) {
            // 部分 Android 7.x/厂商 ROM 对通知 action 或系统图标兼容性较差。
            // 第一次失败时退回最小通知再试一次，避免服务悄悄退化成普通后台服务。
            Log.w(TAG, "保活前台服务启动失败: ${e.message}")
            RunLog.append('W', "保活前台服务启动失败: ${e.message}")
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, buildMinimalNotification(taskName, paused), type)
                running = true
                if (firstStart) {
                    Log.i(TAG, "脚本保活前台服务已使用最小通知启动: $taskName")
                    RunLog.append('I', "保活前台服务已使用最小通知启动: $taskName")
                }
            } catch (fallback: Exception) {
                running = false
                Log.w(TAG, "最小通知启动仍失败: ${fallback.message}")
                RunLog.append('E', "保活前台服务无法启动: ${fallback.message}")
            }
        }
    }

    /** 兼容性兜底：去掉 action 和系统图标，只保留最基本的常驻通知 */
    private fun buildMinimalNotification(taskName: String, paused: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (paused) "脚本已暂停：$taskName" else "脚本运行中：$taskName")
            .setSmallIcon(if (paused) com.forest.android.assistant.R.drawable.ic_pause else com.forest.android.assistant.R.drawable.ic_play)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    /** 通知内容含任务名、暂停/运行状态与能力自检结果（无障碍 / 截屏） */
    private fun buildNotification(taskName: String, paused: Boolean): Notification {
        val a11y = if (GestureClient.available()) "无障碍✓" else "无障碍✗"
        val capture = if (ScreenCapture.captureAvailableCached(this)) "截屏✓" else "截屏✗"
        val toggleIntent = PendingIntent.getService(
            this,
            if (paused) 2 else 3,
            Intent(this, ScriptForegroundService::class.java)
                .setAction(if (paused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScriptForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (paused) "脚本已暂停：$taskName" else "脚本运行中：$taskName")
            .setContentText(if (paused) "已暂停 · $a11y  $capture" else "$a11y  $capture")
            .setSmallIcon(if (paused) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                if (paused) "继续" else "暂停",
                toggleIntent
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopIntent)
            .build()
    }

    /** 用户从最近任务移除界面时记录一笔：脚本可能仍在后台运行，便于区分“被杀”与“正常结束” */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "最近任务已移除，保活服务继续运行")
        RunLog.append('W', "最近任务已移除，脚本保活服务继续运行")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        Log.i(TAG, "脚本保活前台服务已停止")
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ScriptJs"
        private const val CHANNEL_ID = "script_runner"
        private const val NOTIFICATION_ID = 1002
        private const val EXTRA_TASK = "task_name"
        private const val EXTRA_PAUSED = "paused"
        private const val ACTION_STOP = "com.forest.android.assistant.action.STOP_SCRIPT"
        private const val ACTION_PAUSE = "com.forest.android.assistant.action.PAUSE_SCRIPT"
        private const val ACTION_RESUME = "com.forest.android.assistant.action.RESUME_SCRIPT"

        /** 服务是否在运行（供状态自检/日志核对） */
        @Volatile
        var running = false
            private set

        /** 任务开始：拉起保活前台服务 */
        fun start(context: Context, taskName: String) {
            update(context, taskName, paused = false)
        }

        /** 更新保活通知标题与操作按钮（运行中 / 已暂停）。 */
        fun update(context: Context, taskName: String, paused: Boolean = false) {
            try {
                val intent = Intent(context, ScriptForegroundService::class.java)
                    .putExtra(EXTRA_TASK, taskName)
                    .putExtra(EXTRA_PAUSED, paused)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.w(TAG, "更新保活前台服务失败: ${e.message}")
            }
        }

        /** 任务结束：停止保活前台服务 */
        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ScriptForegroundService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "停止保活前台服务失败: ${e.message}")
            }
        }
    }
}
