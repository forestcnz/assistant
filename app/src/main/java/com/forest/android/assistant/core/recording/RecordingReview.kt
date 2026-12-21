package com.forest.android.assistant.core.recording

import android.content.Context
import com.forest.android.assistant.core.flow.FlowCompiler
import com.forest.android.assistant.core.flow.FlowSnippets
import com.forest.android.assistant.core.task.TaskManager
import org.json.JSONObject
import java.io.File

/** 摘要标记保留在任务目录，进程退出也不会丢失已完成的快照。 */
object RecordingReview {
    data class Summary(val steps: Int, val durationMs: Long, val mode: String)
    private const val MARKER = TaskManager.PENDING_REVIEW_MARKER

    fun prepare(context: Context, task: RecordingTask) {
        val steps = task.steps
        val json = JSONObject().put("steps", steps.size)
            // 摘要时长与脚本一致，包含最后一次操作后的等待。
            .put("durationMs", steps.sumOf { it.delayMs + it.durationMs } + task.trailingDelayMs).put("mode", task.mode.label)
        File(TaskManager.taskDir(context, task.name), MARKER).writeText(json.toString())
    }

    private fun directory(context: Context, task: String): File {
        val root = TaskManager.tasksRoot(context).canonicalFile
        val directory = File(root, task).canonicalFile
        require(task.isNotBlank() && directory.parentFile == root && File(directory, MARKER).isFile) { "待确认的录制不存在或已经保存" }
        return directory
    }

    fun read(context: Context, task: String): Summary {
        val json = JSONObject(File(directory(context, task), MARKER).readText())
        return Summary(json.getInt("steps"), json.getLong("durationMs"), json.getString("mode"))
    }

    fun finish(context: Context, task: String) {
        check(File(directory(context, task), MARKER).delete()) { "无法完成保存，请重试" }
    }

    /**
     * 保存为流程任务：先由 FlowCompiler 从 flow.json 派生 task.js，
     * 再按需改名并移除待确认标记。录制阶段本身不直接生成 task.js。
     */
    fun saveAsTask(context: Context, original: String, rawName: String): String = synchronized(TaskManager) {
        val app = context.applicationContext
        val target = checkedName(rawName)
        directory(app, original)
        TaskManager.requireTasksIdle()
        if (target != original) {
            require(!TaskManager.taskDir(app, target).exists()) { "同名任务已存在" }
        }
        FlowCompiler.prepare(app, original)
        if (target != original) {
            TaskManager.renameTask(app, original, target).getOrThrow()
        }
        finish(app, target)
        target
    }

    /** 保存为代码片段：复制流程和素材到片段库后，再删除待确认录制目录。 */
    fun saveAsSnippet(context: Context, original: String, rawName: String, description: String = ""): FlowSnippets.Info =
        synchronized(TaskManager) {
            val app = context.applicationContext
            val target = checkedName(rawName)
            val pendingDir = directory(app, original)
            TaskManager.requireTasksIdle()
            // 片段为每次点击/长按同时保留「坐标点击」与「找图点击」，备用节点禁用，避免重复点击。
            val snippetFlow = runCatching { RecordingTask.buildSnippetFlow(pendingDir) }.getOrNull()
            val info = FlowSnippets.createFromTask(app, target, original, description, snippetFlow)
            try {
                discard(app, original)
            } catch (error: Exception) {
                // 删除待确认目录失败时回滚新片段，避免重试时提示名称重复。
                runCatching { FlowSnippets.delete(app, info.id, info.revision) }
                throw error
            }
            info
        }

    fun pending(context: Context, task: String): Boolean = File(TaskManager.taskDir(context, task), MARKER).isFile

    fun discard(context: Context, task: String) = synchronized(TaskManager) {
        val app = context.applicationContext
        val pendingDir = directory(app, task)
        // 待确认录制目录尚未生成 task.js，不能走普通任务删除入口。
        TaskManager.requireTasksIdle()
        val removed = File(TaskManager.tasksRoot(app), ".deleted-${java.util.UUID.randomUUID()}")
        check(pendingDir.renameTo(removed)) { "无法删除待确认录制" }
        if (!removed.deleteRecursively()) android.util.Log.w("ScriptJs", "录制已删除，部分暂存文件未清理")
    }

    private fun checkedName(rawName: String): String {
        val name = rawName.trim()
        require(name.isNotEmpty() && name.length <= 50 && !name.startsWith('.') &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }) { "请输入合法名称，最多 50 个字符" }
        return name
    }
}
