package com.forest.android.assistant.core.recording

import com.forest.android.assistant.core.flow.FlowCompiler
import com.forest.android.assistant.core.flow.FlowTemplateContent
import org.junit.Assert.*
import org.junit.Test

class RecordingFlowTest {
    @Test fun coordinatesWaitsAndTrailingDelayBecomeEditableFlowNodes() {
        val steps = listOf(
            RecordedOperation(RecordedOperation.Kind.CLICK, listOf(RecordedPoint(10, 20)), 40),
            RecordedOperation(RecordedOperation.Kind.LONG_PRESS, listOf(RecordedPoint(30, 40)), 900, delayMs = 1200),
            RecordedOperation(RecordedOperation.Kind.SWIPE,
                listOf(RecordedPoint(1, 2), RecordedPoint(3, 4)), 650, delayMs = 300)
        )
        val flow = RecordingFlow.build(900, 1600, steps, RecordingMode.COORDINATE_ONLY, trailingDelayMs = 3750)
        assertEquals(1, flow.getInt("schemaVersion"))
        val nodes = flow.getJSONArray("nodes")
        assertEquals(6, nodes.length())
        assertEquals("click", nodes.getJSONObject(0).getString("type"))
        assertEquals("第1步 点击", nodes.getJSONObject(0).getString("title"))
        assertEquals(40, nodes.getJSONObject(0).getJSONObject("props").getInt("duration"))
        assertEquals("wait", nodes.getJSONObject(1).getString("type"))
        assertEquals("等待", nodes.getJSONObject(1).getString("title"))
        assertEquals(1200, nodes.getJSONObject(1).getJSONObject("props").getInt("duration"))
        assertEquals("click", nodes.getJSONObject(2).getString("type"))
        assertEquals("第2步 长按", nodes.getJSONObject(2).getString("title"))
        assertEquals(900, nodes.getJSONObject(2).getJSONObject("props").getInt("duration"))
        assertEquals("wait", nodes.getJSONObject(3).getString("type"))
        assertEquals("等待", nodes.getJSONObject(3).getString("title"))
        assertEquals(300, nodes.getJSONObject(3).getJSONObject("props").getInt("duration"))
        assertEquals("swipe", nodes.getJSONObject(4).getString("type"))
        assertEquals("第3步 滑动", nodes.getJSONObject(4).getString("title"))
        assertEquals("wait", nodes.getJSONObject(5).getString("type"))
        assertEquals("等待", nodes.getJSONObject(5).getString("title"))
        assertEquals(3750, nodes.getJSONObject(5).getJSONObject("props").getInt("duration"))

        val script = FlowCompiler.compile(flow)
        assertTrue(script.contains("click(10, 20, 40)"))
        assertTrue(script.contains("click(30, 40, 900)"))
        assertTrue(script.contains("swipe(1, 2, 3, 4, 650)"))
        assertTrue(script.contains("sleep(1200);"))
        assertTrue(script.contains("sleep(3750);"))
    }

    @Test fun imageModeUsesWaitClickWithRegionAndTapOffset() {
        val point = RecordedPoint(890, 1590)
        val crop = RecordedCrop(800, 1500, 100, 100)
        val region = RecordedCrop.around(point, 600, 900, 1600)
        val step = RecordedOperation(
            RecordedOperation.Kind.CLICK, listOf(point), 40,
            image = "images/step_001.png", crop = crop, searchRegion = region
        )
        val flow = RecordingFlow.build(900, 1600, listOf(step), RecordingMode.IMAGE)
        val nodes = flow.getJSONArray("nodes")
        assertEquals(2, nodes.length())
        val node = nodes.getJSONObject(0)
        assertEquals("waitClick", node.getString("type"))
        assertEquals("第1步 点击", node.getString("title"))
        assertTrue(node.getBoolean("enabled"))
        // 流程任务同样保留未生效的坐标点击备用节点，便于在流程编辑器中切换。
        val alternate = nodes.getJSONObject(1)
        assertEquals("click", alternate.getString("type"))
        assertEquals("第1步 点击", alternate.getString("title"))
        assertFalse(alternate.getBoolean("enabled"))
        val props = node.getJSONObject("props")
        assertEquals("images/step_001.png", props.getString("asset"))
        assertEquals("[300, 1000, 600, 600]", props.getString("region"))
        assertEquals(40, props.getInt("offsetX"))
        assertEquals(40, props.getInt("offsetY"))
        assertEquals(1, props.getInt("missLimit"))
        assertEquals(40, props.getInt("duration"))

        val script = FlowCompiler.compile(flow)
        assertTrue(script.contains("__flowWaitClick(\"images/step_001.png\""))
        assertTrue(script.contains("region: [300, 1000, 600, 600]"))
        assertTrue(script.contains("offsetX: 40, offsetY: 40"))
        assertTrue(script.contains("duration: 40"))
    }

    @Test fun snippetBuildPairsCoordinateAndImageClicksWithOneDisabled() {
        val point = RecordedPoint(890, 1590)
        val crop = RecordedCrop(800, 1500, 100, 100)
        val region = RecordedCrop.around(point, 600, 900, 1600)
        val step = RecordedOperation(
            RecordedOperation.Kind.CLICK, listOf(point), 40,
            image = "images/step_001.png", crop = crop, searchRegion = region
        )

        // 坐标录制保存为片段：坐标节点启用，找图节点禁用
        val coordinate = RecordingFlow.build(900, 1600, listOf(step), RecordingMode.COORDINATE, dualActionNodes = true)
        val coordinateNodes = coordinate.getJSONArray("nodes")
        assertEquals(2, coordinateNodes.length())
        assertEquals("click", coordinateNodes.getJSONObject(0).getString("type"))
        assertTrue(coordinateNodes.getJSONObject(0).getBoolean("enabled"))
        assertEquals("waitClick", coordinateNodes.getJSONObject(1).getString("type"))
        assertFalse(coordinateNodes.getJSONObject(1).getBoolean("enabled"))
        val coordinateScript = FlowCompiler.compile(coordinate)
        assertTrue(coordinateScript.contains("click(890, 1590, 40)"))
        assertFalse(coordinateScript.contains("__flowWaitClick(\"images/step_001.png\""))

        // 图片录制保存为片段：找图节点启用，坐标节点禁用
        val image = RecordingFlow.build(900, 1600, listOf(step), RecordingMode.IMAGE, dualActionNodes = true)
        val imageNodes = image.getJSONArray("nodes")
        assertEquals(2, imageNodes.length())
        assertEquals("waitClick", imageNodes.getJSONObject(0).getString("type"))
        assertTrue(imageNodes.getJSONObject(0).getBoolean("enabled"))
        assertEquals("click", imageNodes.getJSONObject(1).getString("type"))
        assertFalse(imageNodes.getJSONObject(1).getBoolean("enabled"))
        val imageScript = FlowCompiler.compile(image)
        assertTrue(imageScript.contains("__flowWaitClick(\"images/step_001.png\""))
        assertFalse(imageScript.contains("click(890, 1590, 40)"))
    }

    @Test fun straightSampledSwipeBecomesEditableSwipeNode() {
        val points = listOf(RecordedPoint(200, 300), RecordedPoint(202, 250), RecordedPoint(199, 200), RecordedPoint(200, 100))
        val flow = RecordingFlow.build(900, 1600, listOf(
            RecordedOperation(RecordedOperation.Kind.SWIPE, points, 400)
        ), RecordingMode.COORDINATE_ONLY)
        val node = flow.getJSONArray("nodes").getJSONObject(0)
        assertEquals("swipe", node.getString("type"))
        val compiled = FlowCompiler.compile(flow)
        assertTrue(compiled.contains("swipe(200, 300, 200, 100, 400)"))
    }

    @Test fun multiPointSwipeKeepsFullPathAsGestureModule() {
        val points = listOf(RecordedPoint(10, 10), RecordedPoint(200, 200), RecordedPoint(10, 10))
        val flow = RecordingFlow.build(900, 1600, listOf(
            RecordedOperation(RecordedOperation.Kind.SWIPE, points, 400)
        ), RecordingMode.COORDINATE_ONLY)
        val node = flow.getJSONArray("nodes").getJSONObject(0)
        assertEquals("gesture", node.getString("type"))
        assertEquals(3, node.getJSONObject("props").getJSONArray("points").length())
        val script = FlowCompiler.compile(flow)
        assertTrue(script.contains("gesture(400, [10, 10], [200, 200], [10, 10])"))
    }

    @Test fun recordedFlowPassesSnippetValidation() {
        val flow = RecordingFlow.build(900, 1600, listOf(
            RecordedOperation(RecordedOperation.Kind.CLICK, listOf(RecordedPoint(10, 20)), 40),
            RecordedOperation(RecordedOperation.Kind.SWIPE,
                listOf(RecordedPoint(10, 10), RecordedPoint(200, 200), RecordedPoint(10, 10)), 400)
        ), RecordingMode.COORDINATE_ONLY)
        val parsed = FlowTemplateContent.parse(flow.toString())
        assertEquals(2, parsed.getJSONArray("nodes").length())
        val preview = FlowTemplateContent.preview(parsed)
        assertTrue(preview.contains("click(10, 20, 40)"))
        assertTrue(preview.contains("gesture(400, [10, 10], [200, 200], [10, 10])"))
    }
}
