package com.forest.android.assistant.core.task

import android.content.Context
import android.provider.OpenableColumns
import com.forest.android.assistant.core.flow.FlowCompiler
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

/**
 * 任务管理：任务（Task）= 入口脚本 task.js + 素材 + 配置，任务名即目录名。
 * 目录结构与配置约定见 docs/README.md 第 4.2 节。
 */
object TaskManager {

    data class TaskInfo(val name: String)

    /** 新建任务的脚手架类型（设计 docs/README.md 第 4.2 节） */
    enum class Scaffold(val label: String, val desc: String) {
        /** 空白：最小可运行骨架 */
        BLANK("空白", "最小骨架：等待无障碍 + 一次坐标点击"),
        VISUAL("可视化流程", "用步骤树编排点击、找图和条件"),
        /** 签到模板：打开目标应用 → 等按钮 → 点击 → 校验 */
        SIGN_IN("签到模板", "打开目标应用→等按钮→点击→校验（含 designSize）"),
        /** 找图演示：截屏 → 保存/读取模板 → 找图点击 */
        FIND_IMAGE("找图演示", "截屏授权→保存截图→按模板找图并点击（含 images/）")
    }

    /**
     * 任务配置（config.json）。字段缺失时用默认值，解析失败也不影响运行。
     * target：运行前自动拉起的目标应用包名；loop：脚本正常结束后自动循环执行。
     */
    data class TaskConfig(
        val name: String = "",
        val desc: String = "",
        val target: String? = null,
        val loop: TaskLoop = TaskLoop(),
        /** 基准分辨率（config.json 的 designSize，如 [1080,1920]）；0 表示未配置 */
        val designWidth: Int = 0,
        val designHeight: Int = 0
    ) {
        /** 是否配置了基准分辨率 */
        fun hasDesignSize(): Boolean = designWidth > 0 && designHeight > 0
    }

    /** 待确认录制的标记文件：带此标记的任务在确认保存前不进入任务列表。 */
    const val PENDING_REVIEW_MARKER = "recording-review.json"

    /** 任务根目录（应用专属外部存储，无需权限） */
    fun tasksRoot(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "tasks").apply { mkdirs() }
    }

    /** 任务目录 */
    fun taskDir(context: Context, name: String): File = File(tasksRoot(context), name)

    /** 任务入口脚本（固定名 task.js，点击任务即运行） */
    fun scriptFile(context: Context, name: String): File = File(taskDir(context, name), "task.js")

    /** 列出所有任务（含 task.js 的目录）：按用户拖拽设置的顺序排列，未排序的新任务追加在末尾 */
    fun listTasks(context: Context): List<TaskInfo> =
        TaskOrder.ordered(context, taskNamesIn(tasksRoot(context))).map { TaskInfo(it) }

    /** 当前任务名集合（顺序无关）；供任务顺序等逻辑校验名称使用 */
    internal fun availableTaskNames(context: Context): Set<String> =
        taskNamesIn(tasksRoot(context)).toSet()

    /** 扫描任务根目录下包含 task.js 的任务目录；删除标记和待确认录制不计入 */
    private fun taskNamesIn(root: File): List<String> =
        root.listFiles { f ->
            f.isDirectory && !f.name.startsWith(".deleted-") &&
                File(f, "task.js").isFile && !File(f, PENDING_REVIEW_MARKER).isFile
        }
            ?.map { it.name }
            ?: emptyList()

    /** 首次启动时将 APK 内 assets/tasks/ 的任务复制到可写任务目录；已有任务保留用户修改。 */
    @Synchronized
    fun ensureBuiltinTasks(context: Context) {
        val assets = context.assets
        val root = tasksRoot(context)
        TaskZip.recoverImports(root)
        val names = try {
            assets.list("tasks") ?: emptyArray()
        } catch (e: Exception) {
            android.util.Log.e("ScriptJs", "无法读取内置任务列表", e)
            return
        }

        for (name in names) {
            if (builtinSuppressionMarker(root, name).exists()) continue
            val target = File(root, name)
            if (target.exists()) continue
            val temporary = File(root, ".builtin-${java.util.UUID.randomUUID()}")
            try {
                copyAssetDir(assets, "tasks/$name", temporary)
                if (!temporary.renameTo(target)) {
                    throw java.io.IOException("无法安装内置任务：$name")
                }
            } catch (e: Exception) {
                temporary.deleteRecursively()
                android.util.Log.e("ScriptJs", "复制内置任务失败：$name", e)
            }
        }
    }

    private fun copyAssetDir(
        assets: android.content.res.AssetManager,
        assetPath: String,
        target: File
    ) {
        val children = assets.list(assetPath) ?: emptyArray()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            return
        }
        target.mkdirs()
        for (child in children) {
            copyAssetDir(assets, "$assetPath/$child", File(target, child))
        }
    }

    /**
     * 新建任务：生成目录 + 脚手架脚本 + 默认配置。
     * 返回 null 表示名称非法（空/含路径符/重名）。
     */
    @Synchronized
    fun createTask(
        context: Context,
        rawName: String,
        scaffold: Scaffold = Scaffold.BLANK
    ): TaskInfo? {
        val name = rawName.trim()
        if (name.isEmpty() || name.length > 50) return null
        if (name.contains('/') || name.contains('\\')) return null
        val dir = taskDir(context, name)
        if (dir.exists()) return null
        if (!dir.mkdirs()) return null
        File(dir, "task.js").writeText(scaffoldScript(name, scaffold))
        if (scaffold == Scaffold.VISUAL) {
            File(dir, "flow.json").writeText(com.forest.android.assistant.core.flow.FlowCompiler.initialDocument())
        }
        File(dir, "config.json").writeText(scaffoldConfig(name, scaffold))
        // 需要素材的脚手架预建 images/ 目录，避免首次使用还要手动创建
        if (scaffold != Scaffold.BLANK) {
            File(dir, "images").mkdirs()
        }
        return TaskInfo(name)
    }

    /** 复制已保存的任务内容；分组、定时及运行记录保持独立。 */
    @Synchronized
    fun copyTask(context: Context, sourceName: String, rawName: String): Result<TaskInfo> = runCatching {
        requireTasksIdle()
        val name = rawName.trim()
        val source = checkedTaskDir(context, sourceName)
        val target = checkedTaskDir(context, name)
        TaskCopy.create(source, target)
        TaskInfo(name)
    }

    /** 重命名整个任务目录，素材与历史保持相对路径；同步迁移定时设置。 */
    @Synchronized
    fun renameTask(context: Context, oldName: String, rawName: String): Result<TaskInfo> =
        changeTask(context, oldName, rawName)

    @Synchronized
    fun updateTask(
        context: Context, oldName: String, rawName: String, settings: TaskConfig
    ): Result<TaskInfo> = changeTask(context, oldName, rawName, settings)

    private fun changeTask(
        context: Context, oldName: String, rawName: String, settings: TaskConfig? = null
    ): Result<TaskInfo> = runCatching {
        requireTasksIdle()
        val name = rawName.trim()
        val source = checkedTaskDir(context, oldName)
        val target = checkedTaskDir(context, name)
        check(File(source, "task.js").isFile) { "任务不存在" }
        if (name == oldName && settings == null) return@runCatching TaskInfo(name)
        if (name != oldName) check(!target.exists()) { "该任务名称已存在" }
        val configFile = File(source, "config.json")
        val oldConfig = configFile.takeIf { it.isFile }?.readText()
        val config = if (oldConfig != null) JSONObject(oldConfig) else JSONObject()
        config.put("name", name)
        if (settings != null) {
            val loop = settings.loop
            require(loop.count > 0 && loop.durationSec in 1L..MAX_DURATION_SEC && loop.intervalSec >= 0) { "循环参数不合法" }
            require((settings.designWidth == 0 && settings.designHeight == 0) || settings.hasDesignSize()) {
                "请同时填写设计宽度和高度"
            }
            config.put("desc", settings.desc)
            if (settings.target.isNullOrBlank()) config.remove("target") else config.put("target", settings.target)
            if (settings.hasDesignSize()) {
                config.put("designSize", JSONArray().put(settings.designWidth).put(settings.designHeight))
            } else config.remove("designSize")
            val savedLoop = config.optJSONObject("loop") ?: JSONObject()
            config.put("loop", savedLoop.put("mode", loop.mode.key).put("count", loop.count)
                .put("durationSec", loop.durationSec).put("interval", loop.intervalSec))
        }
        TaskOrder.withTaskOrderReference(context, oldName, name) {
            TaskGroups.withTaskReferences(context, oldName, name) {
                val suppressionMarker = if (name != oldName) markBuiltinSuppressed(context, oldName) else null
                try {
                    writeAtomic(configFile, config.toString(2) + "\n")
                } catch (error: Exception) {
                    suppressionMarker?.delete()
                    throw error
                }
                if (name == oldName) return@withTaskReferences TaskInfo(name)
                if (!source.renameTo(target)) {
                    suppressionMarker?.delete()
                    if (oldConfig != null) writeAtomic(configFile, oldConfig) else configFile.delete()
                    error("无法重命名任务目录")
                }
                if (!ScheduleManager.rename(context, oldName, name)) {
                    check(target.renameTo(source)) { "任务已改名为「$name」，但定时迁移失败，请重新设置定时" }
                    suppressionMarker?.delete()
                    if (oldConfig != null) writeAtomic(configFile, oldConfig) else configFile.delete()
                    error("无法迁移定时设置，已恢复原名称")
                }
                TaskInfo(name)
            }
        }
    }

    /** 界面确认后调用；只允许删除任务根目录的直接子任务。 */
    @Synchronized
    fun deleteTask(context: Context, name: String): Result<Unit> = runCatching {
        requireTasksIdle()
        val directory = checkedTaskDir(context, name)
        check(File(directory, "task.js").isFile) { "任务不存在" }
        TaskOrder.withTaskOrderReference(context, name, null) {
            TaskGroups.withTaskReferences(context, name, null) {
                val suppressionMarker = markBuiltinSuppressed(context, name)
                val removed = File(tasksRoot(context), ".deleted-${java.util.UUID.randomUUID()}")
                if (!directory.renameTo(removed)) {
                    suppressionMarker?.delete()
                    error("无法删除任务目录")
                }
                if (!ScheduleManager.remove(context, name)) {
                    check(removed.renameTo(directory)) { "定时取消失败，任务文件暂存于 ${removed.name}" }
                    suppressionMarker?.delete()
                    error("无法取消该任务的定时设置，已恢复任务")
                }
                if (!removed.deleteRecursively()) android.util.Log.w("ScriptJs", "任务已移除，部分临时文件未清理：${removed.name}")
            }
        }
    }

    /** 清空当前所有任务，逐个沿用单任务删除流程以取消定时并清理关联文件。 */
    @Synchronized
    fun deleteAllTasks(context: Context): Result<Int> = runCatching {
        requireTasksIdle()
        var deleted = 0
        val failures = mutableListOf<String>()
        for (task in listTasks(context)) {
            val result = deleteTask(context, task.name)
            if (result.isSuccess) deleted++
            else failures += "${task.name}（${result.exceptionOrNull()?.message ?: "未知错误"}）"
        }
        check(failures.isEmpty()) { "已清空 $deleted 个任务；未删除：${failures.joinToString("、")}" }
        deleted
    }

    /** 内置任务被用户删除或改名后，记录墓碑，避免下次启动又从 APK 复制回来。 */
    private fun markBuiltinSuppressed(context: Context, name: String): File? {
        val builtin = try { context.assets.list("tasks")?.contains(name) == true }
        catch (_: Exception) { false }
        if (!builtin) return null
        val marker = builtinSuppressionMarker(tasksRoot(context), name)
        if (marker.exists()) return null
        check(marker.writeText(name).let { marker.isFile }) { "无法保存内置任务删除状态" }
        return marker
    }

    private fun builtinSuppressionMarker(root: File, name: String): File {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(name.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(root, ".builtin-suppressed-$digest")
    }

    internal fun requireTasksIdle() {
        check(!com.forest.android.assistant.core.recording.RecordingService.active && !com.forest.android.assistant.core.engine.ScriptRunner.state.value.running) {
            "请先完成录制或停止正在运行的任务"
        }
    }

    internal fun checkedTaskDir(context: Context, name: String): File {
        require(name.isNotBlank() && name.length <= 50 && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }) { "任务名称不合法" }
        val root = tasksRoot(context).canonicalFile
        return File(root, name).canonicalFile.also {
            require(it.parentFile == root) { "任务目录超出允许范围" }
        }
    }

    private fun writeAtomic(target: File, text: String) {
        val file = android.util.AtomicFile(target)
        val stream = file.startWrite()
        try {
            stream.write(text.toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    /** 读取任务配置（config.json）；文件缺失/解析失败返回默认配置 */
    fun readConfig(context: Context, name: String): TaskConfig {
        val file = File(taskDir(context, name), "config.json")
        if (!file.isFile) return TaskConfig(name = name)
        return try {
            val json = JSONObject(file.readText())
            val loop = json.optJSONObject("loop")
            // designSize: [w, h]（可选）；非数组/长度不足时视为未配置
            val design = json.optJSONArray("designSize")
            val designW = design?.optInt(0, 0)?.coerceAtLeast(0) ?: 0
            val designH = design?.optInt(1, 0)?.coerceAtLeast(0) ?: 0
            TaskConfig(
                name = json.optString("name", name),
                desc = json.optString("desc", ""),
                target = json.optString("target", "").takeIf { it.isNotBlank() },
                loop = TaskLoop(
                    mode = TaskLoop.Mode.fromKey(loop?.optString("mode", "count") ?: "count"),
                    count = loop?.optInt("count", 1)?.coerceAtLeast(1) ?: 1,
                    durationSec = loop?.optLong("durationSec", 60L)?.coerceIn(1L, MAX_DURATION_SEC) ?: 60L,
                    intervalSec = loop?.optInt("interval", 3)?.coerceAtLeast(0) ?: 3
                ),
                designWidth = designW,
                designHeight = designH
            )
        } catch (e: Exception) {
            TaskConfig(name = name)
        }
    }

    /** 保存整个任务的循环设置；保留配置文件中其他字段及 loop 中的扩展字段。 */
    @Synchronized
    fun updateLoop(context: Context, name: String, loop: TaskLoop): Result<Unit> = runCatching {
        requireTasksIdle()
        require(loop.count > 0 && loop.durationSec in 1L..MAX_DURATION_SEC && loop.intervalSec >= 0) { "循环参数不合法" }
        val directory = checkedTaskDir(context, name)
        check(File(directory, "task.js").isFile) { "任务不存在" }
        val file = File(directory, "config.json")
        val config = if (file.isFile) JSONObject(file.readText()) else JSONObject().put("name", name)
        val savedLoop = config.optJSONObject("loop") ?: JSONObject()
        savedLoop.put("mode", loop.mode.key)
            .put("count", loop.count)
            .put("durationSec", loop.durationSec)
            .put("interval", loop.intervalSec)
        writeAtomic(file, config.put("loop", savedLoop).toString(2) + "\n")
    }

    /** 保存设计尺寸（config.json 的 designSize）；宽度/高度都传 null 表示关闭坐标缩放，保留其他字段。 */
    @Synchronized
    fun updateDesignSize(context: Context, name: String, designWidth: Int?, designHeight: Int?): Result<Unit> = runCatching {
        requireTasksIdle()
        require((designWidth == null && designHeight == null) ||
            (designWidth != null && designHeight != null && designWidth > 0 && designHeight > 0)) {
            "请同时填写正整数的设计宽度和高度，或两项都留空"
        }
        val directory = checkedTaskDir(context, name)
        check(File(directory, "task.js").isFile) { "任务不存在" }
        val file = File(directory, "config.json")
        val config = if (file.isFile) JSONObject(file.readText()) else JSONObject().put("name", name)
        if (designWidth == null || designHeight == null) {
            config.remove("designSize")
        } else {
            config.put("designSize", JSONArray().put(designWidth).put(designHeight))
        }
        writeAtomic(file, config.toString(2) + "\n")
    }

    private const val MAX_DURATION_SEC = 2_147_483_647L

    // ==================== 素材（images/） ====================

    /** 任务素材目录（images/），不存在则创建 */
    fun imagesDir(context: Context, name: String): File =
        File(taskDir(context, name), "images").apply { mkdirs() }

    /** 任务素材图片列表（按名称排序） */
    fun listImages(context: Context, name: String): List<File> =
        imagesDir(context, name).listFiles { f -> f.isFile }?.sortedBy { it.name } ?: emptyList()

    /** 删除素材 */
    fun deleteImage(file: File): Boolean = try {
        file.delete()
    } catch (e: Exception) {
        false
    }

    /** 跨任务选取素材的复制结果：file 为目标文件，reused 表示复用了目标目录已有的同名同内容图片。 */
    data class ImageCopyResult(val file: File, val reused: Boolean)

    /**
     * 跨任务选取素材：把来源图片复制到目标素材目录。
     * 同名同内容直接复用；同名不同内容自动另存，不覆盖目标已有素材。
     */
    fun copyImage(source: File, targetDir: File): ImageCopyResult {
        require(source.isFile) { "来源素材不存在" }
        check(targetDir.mkdirs() || targetDir.isDirectory) { "无法创建素材目录" }
        val existing = File(targetDir, source.name)
        if (existing.isFile && sameContent(source, existing)) return ImageCopyResult(existing, true)
        val target = File(targetDir, uniqueImageName(targetDir, source.name))
        try {
            source.copyTo(target, overwrite = false)
        } catch (error: Exception) {
            target.delete()
            throw error
        }
        return ImageCopyResult(target, false)
    }

    /** 逐块比较文件内容，避免把大图片整体读入内存。 */
    private fun sameContent(first: File, second: File): Boolean {
        if (first.length() != second.length()) return false
        return first.inputStream().use { left ->
            second.inputStream().use { right -> compareStreams(left, right) }
        }
    }

    private fun compareStreams(left: InputStream, right: InputStream): Boolean {
        val leftBuffer = ByteArray(8192)
        val rightBuffer = ByteArray(8192)
        while (true) {
            val leftCount = readBuffer(left, leftBuffer)
            val rightCount = readBuffer(right, rightBuffer)
            if (leftCount != rightCount) return false
            if (leftCount <= 0) return true
            for (index in 0 until leftCount) {
                if (leftBuffer[index] != rightBuffer[index]) return false
            }
        }
    }

    private fun readBuffer(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) break
            offset += read
        }
        return offset
    }

    /** 清理上传或复制素材的文件名；与目标目录已有文件重名时追加 _1、_2 后缀。 */
    internal fun uniqueImageName(directory: File, rawName: String): String {
        val fileName = File(rawName.substringAfterLast('/').substringAfterLast('\\')).name
        val dot = fileName.lastIndexOf('.')
        val rawBase = if (dot > 0) fileName.substring(0, dot) else fileName
        val base = rawBase.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
            .trim()
            .take(100)
            .ifBlank { "image" }
        val rawExtension = if (dot > 0) fileName.substring(dot + 1) else "png"
        val extension = rawExtension.takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) }?.lowercase() ?: "png"
        var candidate = "$base.$extension"
        var index = 1
        while (File(directory, candidate).exists()) {
            candidate = "${base}_$index.$extension"
            index++
        }
        return candidate
    }

    /** 素材信息：文件 + 像素尺寸 + 大小（尺寸按位图头解析，失败为 0） */
    data class ImageInfo(val file: File, val width: Int, val height: Int, val sizeBytes: Long) {
        fun sizeText(): String {
            val kb = sizeBytes / 1024.0
            return if (kb < 1) "$sizeBytes B" else "%.1f KB".format(kb)
        }

        fun dimensionText(): String = if (width > 0 && height > 0) "${width}×$height" else "尺寸未知"
    }

    /** 读取任务全部素材信息（预览/尺寸展示用） */
    fun imageInfos(context: Context, name: String): List<ImageInfo> =
        listImages(context, name).map { file ->
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            try {
                android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
            } catch (_: Exception) {
            }
            ImageInfo(file, bounds.outWidth.coerceAtLeast(0), bounds.outHeight.coerceAtLeast(0), file.length())
        }

    /**
     * 从相册/文件选择导入素材：把 uri 内容复制到任务 images/ 目录。
     * @return 导入后的文件；失败返回 null
     */
    fun importImage(context: Context, taskName: String, uri: android.net.Uri): File? {
        return try {
            val dir = imagesDir(context, taskName)
            val rawName = queryDisplayName(context, uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "imported.png"
            val fileName = rawName.substringAfterLast('/').substringAfterLast('\\')
            val dot = fileName.lastIndexOf('.')
            val rawBase = if (dot > 0) fileName.substring(0, dot) else fileName
            val base = rawBase
                .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
                .trim()
                .take(100)
                .ifBlank { "imported" }
            val rawExtension = if (dot > 0) fileName.substring(dot + 1) else "png"
            val ext = rawExtension
                .takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) }
                ?.lowercase()
                ?: "png"

            // 不重名
            var candidate = "$base.$ext"
            var i = 1
            while (File(dir, candidate).exists()) {
                candidate = "${base}_$i.$ext"
                i++
            }
            val target = File(dir, candidate)
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            if (target.length() == 0L) {
                target.delete()
                null
            } else {
                target
            }
        } catch (e: Exception) {
            null
        }
    }

    /** SAF URI 的末段常是媒体 ID，应优先使用文件提供者返回的显示名。 */
    private fun queryDisplayName(context: Context, uri: android.net.Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) {
                cursor.getString(column)?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    /** 重命名素材；非法名或目标已存在返回 null */
    fun renameImage(file: File, rawName: String): File? {
        val name = rawName.trim().replace('/', '_').replace('\\', '_')
        if (name.isBlank() || name.length > 60) return null
        // 与原扩展名保持一致，避免改坏图片
        val oldExt = file.extension
        val newExt = name.substringAfterLast('.', "")
        val finalName = when {
            newExt.equals(oldExt, ignoreCase = true) -> name
            newExt.isBlank() -> "$name.$oldExt"
            else -> name   // 允许显式改成其他扩展名
        }
        val target = File(file.parentFile, finalName)
        if (target.absolutePath == file.absolutePath) return file
        if (target.exists()) return null
        return try {
            if (file.renameTo(target)) target else null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 重命名前的脚本引用预览：先算好 task.js 里需要改的行，供确认后再落盘。
     * 目标名非法或已存在时返回 null（与 [renameImage] 的校验一致）。
     */
    fun previewImageRename(context: Context, taskName: String, file: File, rawName: String): ImageRenamePreview? {
        val resolved = resolveImageName(file, rawName) ?: return null
        val target = File(file.parentFile, resolved)
        if (target.exists()) return null
        val script = scriptFile(context, taskName).takeIf { it.isFile }
        val plan = script?.let { ScriptRefSync.plan(it.readText(), file.name, resolved) }
        val flowChanges = listOf(FlowCompiler.sourceFile(context, taskName), FlowCompiler.draftFile(context, taskName))
            .filter { it.isFile }
            .mapNotNull { source ->
                val original = source.readText()
                FlowCompiler.replaceImageReferences(original, file.name, resolved)?.let { updated ->
                    ImageReferenceChange(source, original, updated)
                }
            }
        return ImageRenamePreview(file, resolved, script, plan, flowChanges)
    }

    /** 重命名素材并同步脚本引用；成功返回新文件，失败返回 null */
    @Synchronized
    fun renameImageWithScript(preview: ImageRenamePreview): File? {
        val changes = preview.flowChanges.toMutableList()
        val plan = preview.plan
        if (plan != null && plan.hasChanges && preview.scriptFile != null) {
            changes += ImageReferenceChange(preview.scriptFile, plan.original, plan.updated)
        }
        if (!preview.file.isFile || changes.any { !it.file.isFile || it.file.readText() != it.original }) return null
        val target = renameImage(preview.file, preview.newName) ?: return null
        val written = mutableListOf<ImageReferenceChange>()
        return try {
            changes.forEach { change ->
                writeAtomic(change.file, change.updated)
                written += change
            }
            target
        } catch (error: Exception) {
            written.asReversed().forEach { change -> runCatching { writeAtomic(change.file, change.original) } }
            target.renameTo(preview.file)
            null
        }
    }

    /** 素材重命名预览：新文件名、脚本文件与引用替换方案（plan 为空表示无需同步） */
    data class ImageRenamePreview(
        val file: File,
        val newName: String,
        val scriptFile: File?,
        val plan: ScriptRefSync.Plan?,
        val flowChanges: List<ImageReferenceChange> = emptyList()
    )

    data class ImageReferenceChange(val file: File, val original: String, val updated: String)

    /** 解析最终文件名：非法或未变化返回 null */
    private fun resolveImageName(file: File, rawName: String): String? {
        val name = rawName.trim().replace('/', '_').replace('\\', '_')
        if (name.isBlank() || name.length > 60) return null
        val oldExt = file.extension
        val newExt = name.substringAfterLast('.', "")
        val finalName = when {
            newExt.equals(oldExt, ignoreCase = true) -> name
            newExt.isBlank() -> "$name.$oldExt"
            else -> name
        }
        return if (finalName == file.name) null else finalName
    }

    /** 生成不冲突的素材文件名（如 tpl_161530.png） */
    fun suggestImageName(context: Context, taskName: String): String {
        val dir = imagesDir(context, taskName)
        val stamp = java.text.SimpleDateFormat("HHmmss", java.util.Locale.getDefault())
            .format(java.util.Date())
        var candidate = "tpl_$stamp.png"
        var i = 1
        while (File(dir, candidate).exists()) {
            candidate = "tpl_${stamp}_$i.png"
            i++
        }
        return candidate
    }

    private fun scaffoldScript(name: String, scaffold: Scaffold): String = when (scaffold) {
        Scaffold.BLANK -> blankScript(name)
        Scaffold.VISUAL -> "// 可视化流程将在运行前生成。\n"
        Scaffold.SIGN_IN -> signInScript(name)
        Scaffold.FIND_IMAGE -> findImageScript(name)
    }

    private fun scaffoldConfig(name: String, scaffold: Scaffold): String {
        val designSize = when (scaffold) {
            // 空白与可视化流程默认不设置设计尺寸，坐标按真机原始像素执行，避免录制坐标被缩放。
            Scaffold.BLANK, Scaffold.VISUAL -> "null"
            else -> "[1080, 1920]"
        }
        return """
{
    "name": "$name",
    "desc": "${scaffold.desc}",
    "target": "",
    "designSize": $designSize,
    "loop": { "mode": "count", "count": 1, "durationSec": 60, "interval": 0 }
}
""".trim() + "\n"
    }

    /** 空白脚手架：最小可运行骨架 */
    private fun blankScript(name: String): String = """
// 任务：$name（空白脚手架）
// 坐标 API 见 docs/README.md；素材放本任务目录的 images/ 下
auto.waitFor(5000);              // 等待无障碍服务开启（坐标点击依赖）
toastLog("任务开始");

click(400, 300);                 // TODO: 改成你的目标坐标
sleep(1000);

toastLog("任务结束");
""".trim() + "\n"

    /** 签到模板：打开目标应用 → 等按钮 → 点击 → 校验（对齐内置「签到脚手架」） */
    private fun signInScript(name: String): String = """
// 任务：$name（签到模板脚手架）
// 结构：等无障碍 → 申请录屏 → 找签到按钮（失败转坐标兜底）→ 校验成功标记
// 坐标按 config.json 的 designSize(1080x1920) 编写，运行时自动换算；素材放 images/ 下

auto.waitFor(5000);
if (!auto.service) { toastLog("请先开启无障碍服务"); exit(); }

var canFindImage = requestScreenCapture();
log(canFindImage ? "截屏已就绪" : "无截屏能力，改为纯坐标流程");

// 1) 打开目标应用：在 config.json 里填 target 包名，运行前会自动拉起

// 2) 等签到按钮出现并点击；没有模板图时用坐标兜底
var clicked = false;
if (canFindImage) {
    var signBtnTpl = images.read("images/sign_button.png");
    if (signBtnTpl) {
        var p = null;
        var deadline = Date.now() + 8000;
        try {
            while (Date.now() < deadline) {
                var shot = captureScreen();
                if (shot) {
                    try {
                        p = images.findImage(shot, signBtnTpl, { threshold: 0.9 });
                    } finally {
                        images.release(shot);
                    }
                    if (p) break;
                }
                sleep(500);
            }
        } finally {
            images.release(signBtnTpl);
        }
        if (p) {
            click(p.x, p.y);
            clicked = true;
            log("已按图找到签到按钮: (" + p.x + ", " + p.y + ")");
        } else {
            log("未匹配到签到按钮图，使用坐标兜底");
        }
    } else {
        log("未找到签到按钮模板图，使用坐标兜底");
    }
}
if (!clicked) {
    click(540, 1200);            // TODO: 替换为你的签到按钮坐标
    log("已按坐标点击 (540, 1200)");
}
sleep(1500);

// 3) 校验：等到「已签到」标记图片即视为成功
if (canFindImage) {
    var signedTpl = images.read("images/signed.png");
    var done = null;
    if (signedTpl) {
        var checkDeadline = Date.now() + 3000;
        try {
            while (Date.now() < checkDeadline) {
                var checkShot = captureScreen();
                if (checkShot) {
                    try {
                        done = images.findImage(checkShot, signedTpl, { threshold: 0.9 });
                    } finally {
                        images.release(checkShot);
                    }
                    if (done) break;
                }
                sleep(500);
            }
        } finally {
            images.release(signedTpl);
        }
    }
    log(done ? "签到成功 ✓" : "未检测到成功标记，请检查素材或坐标");
} else {
    log("无截屏能力，跳过结果校验");
}
""".trim() + "\n"

    /** 找图演示脚手架：截屏 → 保存截图 → 按模板找图并点击 */
    private fun findImageScript(name: String): String = """
// 任务：$name（找图演示脚手架）
// 用法：首次运行保存 images/screen.png，用它裁出目标按钮存为 images/tpl.png，再次运行即可找图点击
// 素材目录 images/ 已自动创建

if (!requestScreenCapture()) {
    toastLog("请先授权屏幕录制");
    exit();
}

var tpl = images.read("images/tpl.png");
if (!tpl) {
    var shot = captureScreen();
    if (!shot) { toastLog("截屏失败"); exit(); }
    try {
        images.save(shot, "images/screen.png");
        toastLog("已保存 images/screen.png，请裁出目标按钮存为 images/tpl.png");
        log("屏幕尺寸: " + images.width(shot) + "x" + images.height(shot));
    } finally {
        images.release(shot);
    }
    exit();
}

try {
    log("模板尺寸: " + images.width(tpl) + "x" + images.height(tpl));
    var p = null;
    var findDeadline = Date.now() + 10000;
    while (Date.now() < findDeadline) {
        var findShot = captureScreen();
        if (findShot) {
            try {
                p = images.findImage(findShot, tpl, { threshold: 0.9 });
            } finally {
                images.release(findShot);
            }
            if (p) break;
        }
        sleep(500);
    }
    if (!p) { toastLog("未找到目标图片"); exit(); }

    log("找到目标: (" + p.x + ", " + p.y + ")");
    if (click(p.x, p.y)) {
        toastLog("已点击 (" + p.x + ", " + p.y + ")");
    } else {
        toastLog("点击失败：请确认无障碍服务已开启");
    }

    var vanished = false;
    var vanishDeadline = Date.now() + 5000;
    while (Date.now() < vanishDeadline) {
        var vanishShot = captureScreen();
        if (vanishShot) {
            try {
                if (!images.existsImage(vanishShot, tpl, { threshold: 0.9 })) {
                    vanished = true;
                    break;
                }
            } finally {
                images.release(vanishShot);
            }
        }
        sleep(500);
    }
    if (vanished) {
        log("目标已消失，界面已切换");
    } else {
        log("目标仍在屏幕上");
    }
    log("找图演示完成");
} finally {
    images.release(tpl);
}
""".trim() + "\n"
}
