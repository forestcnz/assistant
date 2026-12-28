package com.forest.android.assistant.core.sync

/** 同步实体：任务、常用模板、代码片段和任务根目录下的数据文件。 */
internal enum class SyncEntityType(val label: String) {
    TASK("任务"),
    TEMPLATE("模板"),
    SNIPPET("代码片段"),
    DATA_FILE("数据")
}

internal data class SyncEntity(val type: SyncEntityType, val name: String) {
    /** 本机同步状态中的稳定键，不包含服务器地址。 */
    val key: String
        get() = when (type) {
            SyncEntityType.TASK -> "task:$name"
            SyncEntityType.TEMPLATE -> "template:$name"
            SyncEntityType.SNIPPET -> "snippet:$name"
            SyncEntityType.DATA_FILE -> "file:$name"
        }

    val displayName: String
        get() = when (type) {
            SyncEntityType.TASK -> "任务「$name」"
            SyncEntityType.TEMPLATE -> "模板「$name」"
            SyncEntityType.SNIPPET -> "代码片段「$name」"
            SyncEntityType.DATA_FILE -> when (name) {
                SYNC_GROUP_FILE -> "任务分组"
                SYNC_ORDER_FILE -> "任务顺序"
                SYNC_SCHEDULE_FILE -> "定时任务"
                else -> name
            }
        }

    /** 相对 WebDAV 根目录的路径。 */
    val remotePath: String
        get() = when (type) {
            SyncEntityType.TASK -> "tasks/$name"
            SyncEntityType.TEMPLATE -> ".flow-templates/$name"
            SyncEntityType.SNIPPET -> ".flow-snippets/$name"
            SyncEntityType.DATA_FILE -> name
        }

    val isDirectory: Boolean
        get() = type != SyncEntityType.DATA_FILE
}

/** 单个实体的修改信息：最新修改时间、总大小和文件数，用于判断是否发生变化。 */
internal data class EntityMeta(val mtime: Long, val totalSize: Long, val fileCount: Int) {
    val stamp: String get() = "$mtime:$totalSize:$fileCount"
}

/** 上次成功同步后记录的两端特征，用于识别删除以及双方同时修改。 */
internal data class SyncBaseline(val localStamp: String, val remoteStamp: String)

internal enum class SyncAction { UPLOAD, DOWNLOAD, DELETE_LOCAL, DELETE_REMOTE, SKIP }

internal data class SyncPlanItem(
    val entity: SyncEntity,
    val action: SyncAction,
    val conflict: Boolean,
    val reason: String,
    val local: EntityMeta? = null,
    val remote: EntityMeta? = null
)

internal data class SyncPlan(val items: List<SyncPlanItem>) {
    val actionable: List<SyncPlanItem> get() = items.filter { it.action != SyncAction.SKIP }
    val conflicts: List<SyncPlanItem> get() = actionable.filter { it.conflict }
    val uploads: Int get() = actionable.count { it.action == SyncAction.UPLOAD }
    val downloads: Int get() = actionable.count { it.action == SyncAction.DOWNLOAD }
    val deletesLocal: Int get() = actionable.count { it.action == SyncAction.DELETE_LOCAL }
    val deletesRemote: Int get() = actionable.count { it.action == SyncAction.DELETE_REMOTE }
    val skipped: Int get() = items.count { it.action == SyncAction.SKIP }
}

internal data class SyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val deletedLocal: Int,
    val deletedRemote: Int,
    val skipped: Int,
    val failed: Int,
    val errors: List<String>
) {
    val changed: Boolean
        get() = uploaded + downloaded + deletedLocal + deletedRemote > 0

    fun summary(): String = buildString {
        append("同步完成：上传 $uploaded 项、下载 $downloaded 项")
        if (deletedLocal > 0) append("、删除本机 $deletedLocal 项")
        if (deletedRemote > 0) append("、删除远端 $deletedRemote 项")
        if (skipped > 0) append("、跳过 $skipped 项")
        if (failed > 0) append("、失败 $failed 项")
    }
}

internal object SyncPlanner {
    /**
     * 结合上次同步基线和两端修改时间生成同步计划：
     * 只有一端变化时直接同步；两端都变化时按较新的修改时间选择版本并标记冲突；
     * 一端删除且另一端未修改时同步删除，否则保留修改的一端重新同步。
     */
    fun plan(
        local: Map<SyncEntity, EntityMeta>,
        remote: Map<SyncEntity, EntityMeta>,
        baseline: Map<String, SyncBaseline>
    ): SyncPlan {
        val entities = (local.keys + remote.keys).sortedWith(
            compareBy<SyncEntity> { it.type.ordinal }.thenBy { it.name }
        )
        return SyncPlan(entities.map { entity ->
            decide(entity, local[entity], remote[entity], baseline[entity.key])
        })
    }

    private fun decide(
        entity: SyncEntity,
        local: EntityMeta?,
        remote: EntityMeta?,
        baseline: SyncBaseline?
    ): SyncPlanItem = when {
        local != null && remote != null -> bothExist(entity, local, remote, baseline)
        local != null -> localOnly(entity, local, baseline)
        remote != null -> remoteOnly(entity, remote, baseline)
        else -> SyncPlanItem(entity, SyncAction.SKIP, false, "两侧均不存在")
    }

    private fun bothExist(
        entity: SyncEntity,
        local: EntityMeta,
        remote: EntityMeta,
        baseline: SyncBaseline?
    ): SyncPlanItem {
        if (baseline != null) {
            val localChanged = baseline.localStamp != local.stamp
            val remoteChanged = baseline.remoteStamp != remote.stamp
            return when {
                !localChanged && !remoteChanged ->
                    SyncPlanItem(entity, SyncAction.SKIP, false, "两侧均未修改", local, remote)
                localChanged && !remoteChanged ->
                    SyncPlanItem(entity, SyncAction.UPLOAD, false, "本机有修改", local, remote)
                !localChanged && remoteChanged ->
                    SyncPlanItem(entity, SyncAction.DOWNLOAD, false, "远端有修改", local, remote)
                local.mtime > remote.mtime ->
                    SyncPlanItem(entity, SyncAction.UPLOAD, true, "两侧都有修改，本机修改时间较新", local, remote)
                remote.mtime > local.mtime ->
                    SyncPlanItem(entity, SyncAction.DOWNLOAD, true, "两侧都有修改，远端修改时间较新", local, remote)
                else ->
                    SyncPlanItem(entity, SyncAction.UPLOAD, true, "两侧都有修改且修改时间相同，将上传本机版本", local, remote)
            }
        }
        // 首次同步没有基线，按修改时间决定较新的一端。
        return when {
            local.mtime > remote.mtime ->
                SyncPlanItem(entity, SyncAction.UPLOAD, false, "本机版本修改时间较新", local, remote)
            remote.mtime > local.mtime ->
                SyncPlanItem(entity, SyncAction.DOWNLOAD, false, "远端版本修改时间较新", local, remote)
            local.totalSize == remote.totalSize && local.fileCount == remote.fileCount ->
                SyncPlanItem(entity, SyncAction.SKIP, false, "修改时间与文件信息相同", local, remote)
            else ->
                SyncPlanItem(entity, SyncAction.UPLOAD, true, "修改时间相同但文件信息不同，将上传本机版本", local, remote)
        }
    }

    private fun localOnly(entity: SyncEntity, local: EntityMeta, baseline: SyncBaseline?): SyncPlanItem =
        when {
            baseline == null ->
                SyncPlanItem(entity, SyncAction.UPLOAD, false, "本机新增", local, null)
            baseline.localStamp == local.stamp ->
                SyncPlanItem(entity, SyncAction.DELETE_LOCAL, false, "远端已删除，本机未修改", local, null)
            else ->
                SyncPlanItem(entity, SyncAction.UPLOAD, true, "远端已删除但本机有修改，将重新上传", local, null)
        }

    private fun remoteOnly(entity: SyncEntity, remote: EntityMeta, baseline: SyncBaseline?): SyncPlanItem =
        when {
            baseline == null ->
                SyncPlanItem(entity, SyncAction.DOWNLOAD, false, "远端新增", null, remote)
            baseline.remoteStamp == remote.stamp ->
                SyncPlanItem(entity, SyncAction.DELETE_REMOTE, false, "本机已删除，远端未修改", null, remote)
            else ->
                SyncPlanItem(entity, SyncAction.DOWNLOAD, true, "本机已删除但远端有修改，将重新下载", null, remote)
        }
}
