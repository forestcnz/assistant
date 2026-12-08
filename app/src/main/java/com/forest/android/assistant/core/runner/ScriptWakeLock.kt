package com.forest.android.assistant.core.runner

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log

/**
 * 脚本运行期间的 CPU 唤醒锁。
 *
 * Android 7.x 在息屏后会让 CPU 进入低功耗状态，JS 的 sleep/找图轮询、无障碍手势等待
 * 可能被整体暂停，表现为“任务跑几分钟就不动了”。这里在任务队列运行期间持有
 * PARTIAL_WAKE_LOCK，只保持 CPU 运行，不点亮屏幕；任务结束/停止时立即释放。
 *
 * 唤醒锁带 10 分钟超时并每 5 分钟续期，避免异常路径漏释放导致长期耗电；
 * 进程被杀时系统也会自动释放。
 */
object ScriptWakeLock {

    private const val TAG = "ScriptJs"
    private const val TIMEOUT_MS = 10 * 60 * 1000L
    private const val RENEW_MS = 5 * 60 * 1000L

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var renewing = false

    private val renewRunnable: Runnable = Runnable {
        if (!renewing) return@Runnable
        try {
            wakeLock?.acquire(TIMEOUT_MS)
            handler.postDelayed(renewRunnable, RENEW_MS)
        } catch (e: Exception) {
            Log.w(TAG, "续期 CPU 唤醒锁失败: ${e.message}")
            renewing = false
        }
    }

    /** 任务开始时获取；重复调用会先释放旧锁 */
    @Synchronized
    fun acquire(context: Context) {
        release()
        try {
            val power = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                ?: return
            val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "assistant:script")
            lock.setReferenceCounted(false)
            lock.acquire(TIMEOUT_MS)
            wakeLock = lock
            renewing = true
            handler.postDelayed(renewRunnable, RENEW_MS)
            Log.i(TAG, "已获取 CPU 唤醒锁，息屏后继续执行脚本")
        } catch (e: Exception) {
            Log.w(TAG, "获取 CPU 唤醒锁失败: ${e.message}")
        }
    }

    /** 任务结束/停止时释放 */
    @Synchronized
    fun release() {
        renewing = false
        handler.removeCallbacks(renewRunnable)
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            Log.w(TAG, "释放 CPU 唤醒锁失败: ${e.message}")
        } finally {
            wakeLock = null
        }
    }
}
