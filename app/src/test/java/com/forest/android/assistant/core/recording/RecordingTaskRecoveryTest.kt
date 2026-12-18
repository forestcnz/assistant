package com.forest.android.assistant.core.recording

import com.forest.android.assistant.core.flow.FlowCompiler
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecordingTaskRecoveryTest {
    @get:Rule val temporary = TemporaryFolder()

    /** 构造落盘快照，直接验证进程重启后的流程恢复结果。 */
    private fun snapshot(trailingDelayMs: Long? = null, pending: Boolean = false): File {
        val directory = temporary.newFolder()
        val json = JSONObject()
            .put("version", if (trailingDelayMs == null) 4 else 5)
            .put("mode", "coordinate_only")
            .put("screenSize", JSONArray(listOf(900, 1600)))
            .put("operations", JSONArray().put(JSONObject()
                .put("type", "click")
                .put("points", JSONArray().put(JSONArray(listOf(10, 20))))
                .put("durationMs", 100)))
        trailingDelayMs?.let { json.put("trailingDelayMs", it) }
        File(directory, "recording.json").writeText(json.toString())
        if (pending) File(directory, "recording-review.json").writeText("{}")
        return directory
    }

    @Test fun recoveredScriptKeepsWaitAfterLastClick() {
        val directory = snapshot(trailingDelayMs = 3750)

        RecordingTask.recoverOne(directory)

        val flow = JSONObject(File(directory, "flow.json").readText())
        val nodes = flow.getJSONArray("nodes")
        assertEquals(2, nodes.length())
        assertEquals("wait", nodes.getJSONObject(1).getString("type"))
        val script = File(directory, "task.js").readText()
        assertEquals(FlowCompiler.compile(flow), script)
        assertTrue(script.contains("click(10, 20, 100)"))
        assertTrue(script.contains("sleep(3750);"))
        assertEquals(1, JSONObject(File(directory, "config.json").readText())
            .getJSONObject("loop").getInt("count"))
    }

    @Test fun legacySnapshotStillRecoversWithoutFinalWait() {
        val directory = snapshot()

        RecordingTask.recoverOne(directory)

        val flow = JSONObject(File(directory, "flow.json").readText())
        val nodes = flow.getJSONArray("nodes")
        assertEquals(1, nodes.length())
        assertEquals("click", nodes.getJSONObject(0).getString("type"))
        val script = File(directory, "task.js").readText()
        assertTrue(script.contains("click(10, 20, 100)"))
        assertFalse(script.contains("sleep(3750);"))
    }

    @Test fun pendingRecordingRecoveryOnlyRebuildsFlowJson() {
        val directory = snapshot(trailingDelayMs = 3750, pending = true)

        RecordingTask.recoverOne(directory)

        val flow = JSONObject(File(directory, "flow.json").readText())
        assertEquals(2, flow.getJSONArray("nodes").length())
        // 待确认录制只生成流程 JSON，task.js 留给保存为任务时由 FlowCompiler 派生。
        assertFalse(File(directory, "task.js").exists())
        assertTrue(File(directory, "config.json").isFile)
    }
}
