package com.forest.android.assistant.core.sync

import android.content.Context
import android.util.AtomicFile
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.core.task.TaskZip
import java.io.File
import java.util.UUID

/**
 * 本机文件侧的数据访问：只读取和写入任务根目录下按文件保存的数据，
 * 不包含 SharedPreferences 中的应用设置。
 */
internal class LocalSyncStore(context: Context) {
    private val appContext = context.applicationContext

    private fun root(): File = TaskManager.tasksRoot(appContext)

    /** 扫描本机可同步实体；只包含已保存且合法的任务、模板、代码片段和三个数据文件。 */
    fun scan(): Map<SyncEntity, EntityMeta> = synchronized(TaskManager) {
        val result = linkedMapOf<SyncEntity, EntityMeta>()
        TaskManager.listTasks(appContext).forEach { info ->
            val directory = TaskManager.taskDir(appContext, info.name)
            metaOfFiles(collectRelativeFiles(directory).values)?.let {
                result[SyncEntity(SyncEntityType.TASK, info.name)] = it
            }
        }
        scanResourceDirs(File(root(), ".flow-templates"), SyncEntityType.TEMPLATE, result)
        scanResourceDirs(File(root(), ".flow-snippets"), SyncEntityType.SNIPPET, result)
        SYNC_DATA_FILES.forEach { name ->
            val file = File(root(), name)
            if (file.isFile) {
                result[SyncEntity(SyncEntityType.DATA_FILE, name)] =
                    EntityMeta(file.lastModified(), file.length(), 1)
            }
        }
        result
    }

    /** 模板/代码片段按目录扫描，单个损坏目录不影响其他实体同步。 */
    private fun scanResourceDirs(
        parent: File,
        type: SyncEntityType,
        result: MutableMap<SyncEntity, EntityMeta>
    ) {
        val children = parent.listFiles()?.filter {
            it.isDirectory && !it.name.startsWith(".") && isUuid(it.name)
        }?.sortedBy { it.name }.orEmpty()
        children.forEach { directory ->
            if (!File(directory, "config.json").isFile || !File(directory, "flow.json").isFile) return@forEach
            metaOfFiles(collectRelativeFiles(directory).values)?.let {
                result[SyncEntity(type, directory.name)] = it
            }
        }
    }

    /** 读取实体的可同步文件；目录实体返回相对路径到文件的映射，文件实体返回单个文件。 */
    fun filesFor(entity: SyncEntity): Map<String, File> = synchronized(TaskManager) {
        val target = entityTarget(entity)
        when (entity.type) {
            SyncEntityType.DATA_FILE -> if (target.isFile) mapOf(entity.name to target) else emptyMap()
            else -> if (target.isDirectory) collectRelativeFiles(target) else emptyMap()
        }
    }

    fun entityMeta(entity: SyncEntity): EntityMeta? = synchronized(TaskManager) {
        entityMetaLocked(entity)
    }

    /** 将本机实体的可同步文件修改时间对齐到远端时间，避免下次同步误判为本地修改。 */
    fun setEntityMtime(entity: SyncEntity, mtime: Long) = synchronized(TaskManager) {
        if (mtime <= 0) return@synchronized
        val target = entityTarget(entity)
        when (entity.type) {
            SyncEntityType.DATA_FILE -> if (target.isFile) target.setLastModified(mtime)
            else -> collectRelativeFiles(target).values.forEach { it.setLastModified(mtime) }
        }
    }

    /** 用下载好的目录替换本机任务/模板/代码片段，保留任务原有的运行历史。 */
    fun installDownloadedDir(entity: SyncEntity, sourceDir: File, mtime: Long): EntityMeta =
        synchronized(TaskManager) {
            TaskManager.requireTasksIdle()
            val target = entityTarget(entity)
            target.parentFile?.mkdirs()
            val overwrite = target.exists()
            TaskZip.installTask(sourceDir, target, overwrite)
            if (mtime > 0) {
                collectRelativeFiles(target).values.forEach { it.setLastModified(mtime) }
            }
            entityMetaLocked(entity) ?: error("下载完成后无法读取本机数据")
        }

    /** 用下载好的文件替换根目录数据文件，使用 AtomicFile 保持写入完整。 */
    fun installDownloadedFile(entity: SyncEntity, sourceFile: File, mtime: Long): EntityMeta =
        synchronized(TaskManager) {
            val target = entityTarget(entity)
            target.parentFile?.mkdirs()
            val atomic = AtomicFile(target)
            val out = atomic.startWrite()
            try {
                sourceFile.inputStream().use { it.copyTo(out) }
                atomic.finishWrite(out)
            } catch (error: Exception) {
                atomic.failWrite(out)
                throw error
            }
            if (mtime > 0) target.setLastModified(mtime)
            entityMetaLocked(entity) ?: error("下载完成后无法读取本机文件")
        }

    fun deleteLocal(entity: SyncEntity) = synchronized(TaskManager) {
        TaskManager.requireTasksIdle()
        val target = entityTarget(entity)
        if (target.isDirectory) target.deleteRecursively() else target.delete()
        Unit
    }

    private fun entityMetaLocked(entity: SyncEntity): EntityMeta? {
        val target = entityTarget(entity)
        return when (entity.type) {
            SyncEntityType.DATA_FILE ->
                if (target.isFile) EntityMeta(target.lastModified(), target.length(), 1) else null
            else ->
                if (target.isDirectory) metaOfFiles(collectRelativeFiles(target).values) else null
        }
    }

    private fun entityTarget(entity: SyncEntity): File {
        val root = root()
        return when (entity.type) {
            SyncEntityType.TASK -> TaskManager.checkedTaskDir(appContext, entity.name)
            SyncEntityType.TEMPLATE -> {
                require(isUuid(entity.name)) { "模板 ID 不合法" }
                File(root, ".flow-templates/${entity.name}")
            }
            SyncEntityType.SNIPPET -> {
                require(isUuid(entity.name)) { "代码片段 ID 不合法" }
                File(root, ".flow-snippets/${entity.name}")
            }
            SyncEntityType.DATA_FILE -> {
                require(entity.name in SYNC_DATA_FILES) { "不支持的数据文件：${entity.name}" }
                File(root, entity.name)
            }
        }
    }

    private fun collectRelativeFiles(directory: File): LinkedHashMap<String, File> {
        val result = linkedMapOf<String, File>()
        if (!directory.isDirectory) return result
        fun walk(current: File, prefix: String) {
            val children = current.listFiles()?.sortedBy { it.name } ?: return
            children.forEach { child ->
                val relative = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                // 跳过编辑器草稿、运行历史、素材临时文件等不参与同步的内容。
                if (child.name.startsWith(".")) return@forEach
                if (child.name == "flow.draft.json" || child.name == "history.jsonl") return@forEach
                if (child.isDirectory) walk(child, relative)
                else if (child.isFile) result[relative] = child
            }
        }
        walk(directory, "")
        return result
    }

    private fun metaOfFiles(files: Collection<File>): EntityMeta? {
        if (files.isEmpty()) return null
        var mtime = 0L
        var size = 0L
        files.forEach { file ->
            if (file.lastModified() > mtime) mtime = file.lastModified()
            size += file.length().coerceAtLeast(0L)
        }
        return EntityMeta(mtime, size, files.size)
    }

    private fun isUuid(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
}
