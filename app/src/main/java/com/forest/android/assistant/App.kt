package com.forest.android.assistant

import android.app.Application
import android.content.ComponentCallbacks
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import com.forest.android.assistant.core.editor.ApiDocs
import com.forest.android.assistant.core.floaty.ConsoleOverlay
import com.forest.android.assistant.core.floaty.FloatyManager
import com.forest.android.assistant.core.floaty.TempScriptOverlay
import com.forest.android.assistant.core.gesture.AccessibilityGuard
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.image.ImageApi
import com.forest.android.assistant.core.recording.RecordingTask
import com.forest.android.assistant.core.runner.RunLog
import kotlin.concurrent.thread

/**
 * 应用入口：初始化脚本运行器（悬浮停止回调）；
 * 生成 API 声明文件（.d.ts）供编辑器补全与外部查阅；
 * 注册配置变化回调，旋转/分屏后把悬浮球与控制台收回屏内。
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        RunLog.init(this)           // 先初始化日志落盘与崩溃处理，后续异常才能留痕
        ScriptRunner.attach(this)   // 初始化运行器：绑定悬浮球/停止回调与任务列表来源
        // 上次进程在任务中途被回收时，日志页给出明确提示，而不是空白
        RunLog.consumeUncleanExit(this)?.let { ScriptRunner.appendLog(it, 'W') }
        AccessibilityGuard.start(this)   // 无障碍掉线守护：掉线提示 + 自动引导重开
        ApiDocs.writeDts(this)      // 生成 files/api/script-js.d.ts

        // 进程重启后补全崩溃前只写了 recording.json 的录制任务（重建 flow.json/配置），
        // 放到后台线程，避免拖慢启动
        thread(start = true, isDaemon = true, name = "recording-recover") {
            runCatching { RecordingTask.recoverPending(this) }
        }

        // 旋转/分辨率变化后重算悬浮窗边界：否则浮层可能半出屏（旋转后按钮点不到）
        registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                FloatyManager.onScreenSizeChanged(this@App)
                ConsoleOverlay.onScreenSizeChanged(this@App)
                // 临时脚本坐标按物理像素保存，旋转/分辨率变化后清空并退出，提示重新定点
                TempScriptOverlay.onScreenSizeChanged(this@App)
            }

            override fun onLowMemory() {
            }
        })

    }

    /** 系统内存紧张时落一条日志，便于排查长时间运行后的 OOM/被杀 */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            RunLog.memoryWarning(level)
        }
        // 运行中内存偏低时主动丢弃可重建的灰度/模板缓存，优先保证当前脚本的截图与 OCR
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ImageApi.trimMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        RunLog.memoryWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        ImageApi.trimMemory()
    }
}
