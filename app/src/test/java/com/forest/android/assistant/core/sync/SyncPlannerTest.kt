package com.forest.android.assistant.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPlannerTest {
    private val task = SyncEntity(SyncEntityType.TASK, "签到")
    private val localMeta = EntityMeta(2_000L, 100L, 2)
    private val remoteMeta = EntityMeta(1_000L, 90L, 2)
    private val baseline = mapOf(task.key to SyncBaseline(localMeta.stamp, remoteMeta.stamp))

    @Test fun firstSyncUploadsNewLocalAndDownloadsNewRemote() {
        val localOnly = SyncEntity(SyncEntityType.TASK, "本机新增")
        val remoteOnly = SyncEntity(SyncEntityType.TEMPLATE, "11111111-1111-1111-1111-111111111111")
        val plan = SyncPlanner.plan(
            local = mapOf(localOnly to localMeta),
            remote = mapOf(remoteOnly to remoteMeta),
            baseline = emptyMap()
        )
        val byKey = plan.items.associateBy { it.entity.key }
        assertEquals(SyncAction.UPLOAD, byKey.getValue(localOnly.key).action)
        assertFalse(byKey.getValue(localOnly.key).conflict)
        assertEquals(SyncAction.DOWNLOAD, byKey.getValue(remoteOnly.key).action)
        assertFalse(byKey.getValue(remoteOnly.key).conflict)
    }

    @Test fun baselineSkipsUnchangedEntity() {
        val plan = SyncPlanner.plan(mapOf(task to localMeta), mapOf(task to remoteMeta), baseline)
        assertEquals(SyncAction.SKIP, plan.items.single().action)
        assertTrue(plan.actionable.isEmpty())
        assertEquals(1, plan.skipped)
    }

    @Test fun localOnlyUnchangedSinceBaselineDeletesLocal() {
        val plan = SyncPlanner.plan(mapOf(task to localMeta), emptyMap(), baseline)
        val item = plan.items.single()
        assertEquals(SyncAction.DELETE_LOCAL, item.action)
        assertFalse(item.conflict)
    }

    @Test fun localOnlyModifiedSinceBaselineUploadsWithConflict() {
        val changed = localMeta.copy(mtime = 3_000L)
        val plan = SyncPlanner.plan(mapOf(task to changed), emptyMap(), baseline)
        val item = plan.items.single()
        assertEquals(SyncAction.UPLOAD, item.action)
        assertTrue(item.conflict)
    }

    @Test fun remoteOnlyUnchangedSinceBaselineDeletesRemote() {
        val plan = SyncPlanner.plan(emptyMap(), mapOf(task to remoteMeta), baseline)
        val item = plan.items.single()
        assertEquals(SyncAction.DELETE_REMOTE, item.action)
        assertFalse(item.conflict)
    }

    @Test fun remoteOnlyModifiedSinceBaselineDownloadsWithConflict() {
        val changed = remoteMeta.copy(mtime = 5_000L)
        val plan = SyncPlanner.plan(emptyMap(), mapOf(task to changed), baseline)
        val item = plan.items.single()
        assertEquals(SyncAction.DOWNLOAD, item.action)
        assertTrue(item.conflict)
    }

    @Test fun onlyOneSideChangedSyncsThatSide() {
        val localChanged = localMeta.copy(totalSize = 120L)
        val plan = SyncPlanner.plan(mapOf(task to localChanged), mapOf(task to remoteMeta), baseline)
        val item = plan.items.single()
        assertEquals(SyncAction.UPLOAD, item.action)
        assertFalse(item.conflict)

        val remoteChanged = remoteMeta.copy(totalSize = 130L)
        val plan2 = SyncPlanner.plan(mapOf(task to localMeta), mapOf(task to remoteChanged), baseline)
        val item2 = plan2.items.single()
        assertEquals(SyncAction.DOWNLOAD, item2.action)
        assertFalse(item2.conflict)
    }

    @Test fun bothChangedConflictPicksByNewerMtime() {
        val newerLocal = localMeta.copy(mtime = 8_000L, totalSize = 110L)
        val remoteChanged = remoteMeta.copy(totalSize = 95L)
        val upload = SyncPlanner.plan(mapOf(task to newerLocal), mapOf(task to remoteChanged), baseline)
        assertEquals(SyncAction.UPLOAD, upload.items.single().action)
        assertTrue(upload.items.single().conflict)

        val localChanged = localMeta.copy(mtime = 2_100L, totalSize = 110L)
        val newerRemote = remoteMeta.copy(mtime = 9_000L, totalSize = 95L)
        val download = SyncPlanner.plan(mapOf(task to localChanged), mapOf(task to newerRemote), baseline)
        assertEquals(SyncAction.DOWNLOAD, download.items.single().action)
        assertTrue(download.items.single().conflict)
    }

    @Test fun bothChangedEqualTimeKeepsLocalAndMarksConflict() {
        val localChanged = EntityMeta(5_000L, 110L, 2)
        val remoteChanged = EntityMeta(5_000L, 95L, 2)
        val plan = SyncPlanner.plan(mapOf(task to localChanged), mapOf(task to remoteChanged), baseline)
        val item = plan.items.single()
        assertEquals(SyncAction.UPLOAD, item.action)
        assertTrue(item.conflict)
    }

    @Test fun firstSyncWithoutBaselineComparesMtime() {
        val upload = SyncPlanner.plan(mapOf(task to localMeta), mapOf(task to remoteMeta), emptyMap())
        assertEquals(SyncAction.UPLOAD, upload.items.single().action)
        assertFalse(upload.items.single().conflict)

        val download = SyncPlanner.plan(
            mapOf(task to remoteMeta.copy(mtime = 500L)),
            mapOf(task to remoteMeta),
            emptyMap()
        )
        assertEquals(SyncAction.DOWNLOAD, download.items.single().action)
    }
}
