package com.forest.android.assistant.core.sync

import android.content.Context
import com.forest.android.assistant.core.task.ScheduleManager
import com.forest.android.assistant.core.task.TaskManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class ClearRemoteResult(val deleted: Int, val errors: List<String>)

/** WebDAV 数据同步：扫描、比较并按确认后的计划上传/下载/删除。 */
internal class SyncEngine(context: Context, config: WebDavConfig) {
    private val appContext = context.applicationContext
    private val client = WebDavClient(config)
    private val local = LocalSyncStore(appContext)

    val serverUrl: String get() = client.normalizedBaseUrl

    fun testConnection() = client.testConnection()

    /**
     * 清空当前 WebDAV 目录下的全部文件，并清除本机同步基线；不删除任何本地任务或素材。
     * 先校验远端可访问，再清除基线后删除，避免中途失败后下次同步把远端删除传播到本地。
     */
    fun clearRemote(): ClearRemoteResult {
        val entries = client.listDirectory("")
        SyncStateStore.clearServer(appContext, serverUrl)
        var deleted = 0
        val errors = mutableListOf<String>()
        entries.forEach { entry ->
            try {
                if (entry.isDirectory) deleteRemoteTree(entry.relativePath, directory = true)
                else client.delete(entry.relativePath, directory = false)
                deleted++
            } catch (error: Exception) {
                errors += "${entry.relativePath} 删除失败：${error.message ?: "未知错误"}"
            }
        }
        return ClearRemoteResult(deleted, errors)
    }

    /** 扫描两端并结合本机基线生成同步计划，不修改任何数据。 */
    fun scan(): SyncPlan {
        // 扫描前先确认连接与远程目录可用，避免目录不存在时生成不准确的计划。
        client.testConnection()
        val localMeta = local.scan()
        val remoteMeta = scanRemote()
        val state = SyncStateStore.load(appContext, serverUrl)
        return SyncPlanner.plan(localMeta, remoteMeta, state.entities)
    }

    /** 按计划执行同步；单个实体失败不会中断其他实体，错误会汇总返回。 */
    fun execute(plan: SyncPlan): SyncResult {
        TaskManager.requireTasksIdle()
        val state = SyncStateStore.load(appContext, serverUrl).entities.toMutableMap()
        var uploaded = 0
        var downloaded = 0
        var deletedLocal = 0
        var deletedRemote = 0
        var skipped = 0
        var failed = 0
        val errors = mutableListOf<String>()
        var schedulesChanged = false

        plan.items.forEach { item ->
            when (item.action) {
                SyncAction.SKIP -> {
                    skipped++
                    if (item.local != null && item.remote != null) {
                        state[item.entity.key] = SyncBaseline(item.local.stamp, item.remote.stamp)
                    }
                }
                SyncAction.UPLOAD -> try {
                    state[item.entity.key] = uploadEntity(item.entity)
                    uploaded++
                } catch (error: Exception) {
                    failed++
                    errors += "${item.entity.displayName}上传失败：${error.message ?: "未知错误"}"
                }
                SyncAction.DOWNLOAD -> try {
                    state[item.entity.key] = downloadEntity(item.entity)
                    downloaded++
                    if (item.entity.type == SyncEntityType.DATA_FILE && item.entity.name == SYNC_SCHEDULE_FILE) {
                        schedulesChanged = true
                    }
                } catch (error: Exception) {
                    failed++
                    errors += "${item.entity.displayName}下载失败：${error.message ?: "未知错误"}"
                }
                SyncAction.DELETE_LOCAL -> try {
                    local.deleteLocal(item.entity)
                    state.remove(item.entity.key)
                    deletedLocal++
                    if (item.entity.type == SyncEntityType.DATA_FILE && item.entity.name == SYNC_SCHEDULE_FILE) {
                        schedulesChanged = true
                    }
                } catch (error: Exception) {
                    failed++
                    errors += "${item.entity.displayName}删除本机失败：${error.message ?: "未知错误"}"
                }
                SyncAction.DELETE_REMOTE -> try {
                    deleteRemoteEntity(item.entity)
                    state.remove(item.entity.key)
                    deletedRemote++
                } catch (error: Exception) {
                    failed++
                    errors += "${item.entity.displayName}删除远端失败：${error.message ?: "未知错误"}"
                }
            }
        }

        // 清理两侧都已不存在的历史基线。
        val currentKeys = plan.items.map { it.entity.key }.toSet()
        state.keys.retainAll(currentKeys)
        SyncStateStore.save(appContext, serverUrl, state, System.currentTimeMillis())
        if (schedulesChanged) {
            runCatching { ScheduleManager.reconcile(appContext) }
                .onFailure {
                    failed++
                    errors += "定时任务重新注册失败：${it.message ?: "未知错误"}"
                }
        }
        return SyncResult(uploaded, downloaded, deletedLocal, deletedRemote, skipped, failed, errors)
    }

    private fun scanRemote(): Map<SyncEntity, EntityMeta> {
        val result = linkedMapOf<SyncEntity, EntityMeta>()
        val rootEntries = client.listDirectory("")
        SYNC_DATA_FILES.forEach { name ->
            val entry = rootEntries.firstOrNull { !it.isDirectory && it.relativePath == name } ?: return@forEach
            result[SyncEntity(SyncEntityType.DATA_FILE, name)] = EntityMeta(entry.lastModified, entry.size, 1)
        }
        val groups = listOf(
            Triple("tasks", SyncEntityType.TASK) { name: String -> validTaskName(name) },
            Triple(".flow-templates", SyncEntityType.TEMPLATE) { name: String -> isUuid(name) },
            Triple(".flow-snippets", SyncEntityType.SNIPPET) { name: String -> isUuid(name) }
        )
        groups.forEach { (remoteDir, type, validator) ->
            val dirEntry = rootEntries.firstOrNull { it.isDirectory && it.relativePath == remoteDir } ?: return@forEach
            val children = client.listDirectory(dirEntry.relativePath)
            children.filter { it.isDirectory }.forEach { child ->
                val name = child.relativePath.substringAfterLast('/')
                if (!validator(name)) return@forEach
                val entity = SyncEntity(type, name)
                val files = client.listTree(entity.remotePath).filter { !it.isDirectory }
                if (!validRemoteEntity(entity, files)) return@forEach
                val meta = metaOfRemoteFiles(files, "${entity.remotePath}/") ?: return@forEach
                result[entity] = meta
            }
        }
        return result
    }

    private fun validRemoteEntity(entity: SyncEntity, files: List<WebDavClient.Entry>): Boolean {
        val prefix = "${entity.remotePath}/"
        val names = files.mapNotNull { entry ->
            if (!entry.relativePath.startsWith(prefix)) null else entry.relativePath.removePrefix(prefix)
        }.toSet()
        return when (entity.type) {
            SyncEntityType.TASK -> "task.js" in names
            SyncEntityType.TEMPLATE, SyncEntityType.SNIPPET -> "config.json" in names && "flow.json" in names
            SyncEntityType.DATA_FILE -> true
        }
    }

    private fun metaOfRemoteFiles(files: List<WebDavClient.Entry>, prefix: String): EntityMeta? {
        val matched = files.filter { !it.isDirectory && it.relativePath.startsWith(prefix) }
        if (matched.isEmpty()) return null
        return EntityMeta(
            matched.maxOf { it.lastModified },
            matched.sumOf { it.size.coerceAtLeast(0L) },
            matched.size
        )
    }

    private fun uploadEntity(entity: SyncEntity): SyncBaseline {
        val files = local.filesFor(entity)
        check(files.isNotEmpty()) { "本机没有可上传的文件" }
        val remotePath = entity.remotePath
        val parent = remotePath.substringBeforeLast('/', "")
        client.ensureDirectory("")
        if (parent.isNotEmpty()) client.ensureDirectory(parent)
        if (entity.isDirectory) {
            val tempDir = (if (parent.isEmpty()) "" else "$parent/") + ".sync-tmp-${UUID.randomUUID()}"
            try {
                client.ensureDirectory(tempDir)
                files.forEach { (relative, file) ->
                    val remoteFile = "$tempDir/$relative"
                    val remoteParent = remoteFile.substringBeforeLast('/', "")
                    if (remoteParent.isNotEmpty()) client.ensureDirectory(remoteParent)
                    client.upload(remoteFile, file)
                }
                deleteRemoteTree(remotePath, directory = true)
                if (!client.move(tempDir, true, remotePath, true)) {
                    // 服务器不支持 MOVE 时退回直接写入目标目录。
                    client.ensureDirectory(remotePath)
                    files.forEach { (relative, file) ->
                        val remoteFile = "$remotePath/$relative"
                        val remoteParent = remoteFile.substringBeforeLast('/', "")
                        if (remoteParent.isNotEmpty()) client.ensureDirectory(remoteParent)
                        client.upload(remoteFile, file)
                    }
                    runCatching { deleteRemoteTree(tempDir, directory = true) }
                }
            } catch (error: Exception) {
                runCatching { deleteRemoteTree(tempDir, directory = true) }
                throw error
            }
            val remoteFiles = client.listTree(remotePath).filter { !it.isDirectory }
            val remoteMeta = metaOfRemoteFiles(remoteFiles, "$remotePath/") ?: error("远端同步结果为空")
            if (remoteMeta.mtime > 0) local.setEntityMtime(entity, remoteMeta.mtime)
            val localMeta = local.entityMeta(entity) ?: error("同步后无法读取本机数据")
            return SyncBaseline(localMeta.stamp, remoteMeta.stamp)
        } else {
            val source = files.values.first()
            val tempFile = (if (parent.isEmpty()) "" else "$parent/") + ".sync-tmp-${UUID.randomUUID()}"
            try {
                client.upload(tempFile, source)
                client.delete(remotePath, directory = false)
                if (!client.move(tempFile, false, remotePath, false)) {
                    client.upload(remotePath, source)
                    runCatching { client.delete(tempFile, false) }
                }
            } catch (error: Exception) {
                runCatching { client.delete(tempFile, false) }
                throw error
            }
            val entry = statDataFile(entity.name) ?: error("无法读取远端文件信息")
            if (entry.lastModified > 0) local.setEntityMtime(entity, entry.lastModified)
            val localMeta = local.entityMeta(entity) ?: error("同步后无法读取本机数据")
            return SyncBaseline(localMeta.stamp, EntityMeta(entry.lastModified, entry.size, 1).stamp)
        }
    }

    private fun downloadEntity(entity: SyncEntity): SyncBaseline {
        val tempRoot = File(appContext.cacheDir, "webdav-sync-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            if (entity.isDirectory) {
                val remoteFiles = client.listTree(entity.remotePath).filter { !it.isDirectory }
                check(remoteFiles.isNotEmpty()) { "远端没有可下载的文件" }
                check(remoteFiles.size <= MAX_DOWNLOAD_FILES) { "远端文件数量过多" }
                check(remoteFiles.sumOf { it.size.coerceAtLeast(0L) } <= MAX_DOWNLOAD_BYTES) { "远端内容过大" }
                val prefix = "${entity.remotePath}/"
                val tempDir = File(tempRoot, "entity").apply { mkdirs() }
                remoteFiles.forEach { entry ->
                    check(entry.relativePath.startsWith(prefix)) { "远端路径异常：${entry.relativePath}" }
                    val relative = entry.relativePath.removePrefix(prefix)
                    check(isSafeRelativePath(relative)) { "远端路径不合法：$relative" }
                    val target = File(tempDir, relative)
                    check(target.canonicalPath.startsWith(tempDir.canonicalPath + File.separator)) {
                        "远端路径不合法：$relative"
                    }
                    target.parentFile?.mkdirs()
                    client.download(entry.relativePath, target)
                }
                validateDownloadedDir(entity, tempDir)
                val remoteMeta = metaOfRemoteFiles(remoteFiles, prefix) ?: error("远端内容为空")
                val localMeta = local.installDownloadedDir(entity, tempDir, remoteMeta.mtime)
                return SyncBaseline(localMeta.stamp, remoteMeta.stamp)
            } else {
                val entry = statDataFile(entity.name) ?: error("远端文件不存在")
                check(entry.size <= MAX_DATA_FILE_BYTES) { "远端文件过大" }
                val tempFile = File(tempRoot, "entity.bin")
                client.download(entity.remotePath, tempFile)
                validateDownloadedFile(entity, tempFile)
                val localMeta = local.installDownloadedFile(entity, tempFile, entry.lastModified)
                return SyncBaseline(localMeta.stamp, EntityMeta(entry.lastModified, entry.size, 1).stamp)
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun statDataFile(name: String): WebDavClient.Entry? =
        client.listDirectory("").firstOrNull { !it.isDirectory && it.relativePath == name }

    private fun validateDownloadedDir(entity: SyncEntity, directory: File) {
        when (entity.type) {
            SyncEntityType.TASK -> {
                val script = File(directory, "task.js")
                check(script.isFile && script.length() > 0) { "远端任务缺少有效的 task.js" }
            }
            SyncEntityType.TEMPLATE, SyncEntityType.SNIPPET -> {
                parseJsonObject(File(directory, "config.json"), "config.json")
                parseJsonObject(File(directory, "flow.json"), "flow.json")
            }
            SyncEntityType.DATA_FILE -> Unit
        }
    }

    private fun validateDownloadedFile(entity: SyncEntity, file: File) {
        check(file.length() <= MAX_DATA_FILE_BYTES) { "${entity.displayName}文件过大" }
        val text = file.readText()
        if (entity.name == SYNC_SCHEDULE_FILE) {
            runCatching { JSONArray(text) }.getOrElse { error("远端定时任务格式无效") }
        } else {
            runCatching { JSONObject(text) }.getOrElse { error("远端${entity.displayName}格式无效") }
        }
    }

    private fun parseJsonObject(file: File, name: String) {
        check(file.isFile) { "远端缺少 $name" }
        check(file.length() <= MAX_CONFIG_BYTES) { "远端 $name 过大" }
        runCatching { JSONObject(file.readText()) }.getOrElse { error("远端 $name 格式无效") }
    }

    private fun deleteRemoteEntity(entity: SyncEntity) {
        if (entity.isDirectory) deleteRemoteTree(entity.remotePath, directory = true)
        else client.delete(entity.remotePath, directory = false)
    }

    private fun deleteRemoteTree(relativeDir: String, directory: Boolean) {
        if (!directory) {
            client.delete(relativeDir, directory = false)
            return
        }
        val entries = client.listTree(relativeDir)
        entries.filter { !it.isDirectory }
            .sortedByDescending { it.relativePath.count { ch -> ch == '/' } }
            .forEach { client.delete(it.relativePath, directory = false) }
        entries.filter { it.isDirectory }
            .sortedByDescending { it.relativePath.count { ch -> ch == '/' } }
            .forEach { client.delete(it.relativePath, directory = true) }
        client.delete(relativeDir, directory = true)
    }

    private fun isSafeRelativePath(path: String): Boolean {
        if (path.isBlank() || path.startsWith('/') || path.contains('\\')) return false
        return path.split('/').all { part ->
            part.isNotEmpty() && part != "." && part != ".." && part.none { it.isISOControl() }
        }
    }

    private fun validTaskName(name: String): Boolean =
        name.isNotBlank() && name.length <= 50 && name != "." && name != ".." &&
            !name.startsWith(".deleted-") &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }

    private fun isUuid(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    private companion object {
        const val MAX_DOWNLOAD_FILES = 2_000
        const val MAX_DOWNLOAD_BYTES = 2L * 1024 * 1024 * 1024
        const val MAX_DATA_FILE_BYTES = 8L * 1024 * 1024
        const val MAX_CONFIG_BYTES = 32L * 1024 * 1024
    }
}
