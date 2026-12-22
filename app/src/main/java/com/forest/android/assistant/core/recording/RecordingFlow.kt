package com.forest.android.assistant.core.recording

import org.json.JSONArray
import org.json.JSONObject

/**
 * 把录制的操作步骤转换为统一的可视化流程 JSON。
 * 录制只产出流程源文件 flow.json，运行前再由 FlowCompiler 生成 task.js；
 * 保存为代码片段时也直接复用同一份流程节点，避免两套格式分叉。
 */
object RecordingFlow {
    /** 单步录制操作按固定 ID 编号，恢复和重新生成时保持结果稳定。 */
    fun build(
        width: Int,
        height: Int,
        steps: List<RecordedOperation>,
        mode: RecordingMode = RecordingMode.COORDINATE,
        searchRegionWidth: Int = DEFAULT_SEARCH_REGION_SIZE,
        searchRegionHeight: Int = DEFAULT_SEARCH_REGION_SIZE,
        trailingDelayMs: Long = 0,
        // 录制任务与代码片段都为每次点击/长按同时生成「坐标点击」与「找图点击」两个节点：
        // 当前录制方式对应的节点启用，另一个禁用，方便在流程编辑器里直接切换而不重复点击。
        dualActionNodes: Boolean = true
    ): JSONObject {
        val nodes = JSONArray()
        steps.forEachIndexed { index, step ->
            val number = index + 1
            // 上一步完成到本步开始之间的等待显式生成等待节点，方便在流程编辑器里调整。
            if (step.delayMs > 0) {
                nodes.put(waitNode("record_${number}_wait", step.delayMs))
            }
            val point = step.points.first()
            when (step.kind) {
                RecordedOperation.Kind.CLICK, RecordedOperation.Kind.LONG_PRESS -> {
                    val title = "第${number}步 " + if (step.kind == RecordedOperation.Kind.LONG_PRESS) "长按" else "点击"
                    val duration = step.durationMs.coerceIn(1, 60_000)
                    val hasImage = step.image != null && step.crop != null
                    // 图片模式只在点击/长按时通过找图定位；记录坐标时仍按坐标执行。
                    val preferImage = mode == RecordingMode.IMAGE && hasImage
                    fun clickProps(): JSONObject = JSONObject()
                        .put("x", point.x)
                        .put("y", point.y)
                        .put("duration", duration)
                        .put("failure", "skip")
                    fun waitClickProps(): JSONObject {
                        val crop = step.crop!!
                        val region = step.searchRegion ?: pageRegion(
                            point, width, height, searchRegionWidth, searchRegionHeight
                        )
                        val offsetX = (point.x - crop.left - crop.width / 2).coerceIn(-2000, 2000)
                        val offsetY = (point.y - crop.top - crop.height / 2).coerceIn(-2000, 2000)
                        return JSONObject()
                            .put("asset", step.image)
                            .put("threshold", 0.9)
                            .put("region", regionText(region))
                            // 录制时的找图只取当帧：missLimit=1 命中失败即跳过，不长时间等待。
                            .put("timeout", 1000)
                            .put("poll", 300)
                            .put("offsetX", offsetX)
                            .put("offsetY", offsetY)
                            .put("afterWait", 0)
                            .put("stable", false)
                            .put("clickRetry", 0)
                            .put("retryGap", 300)
                            .put("missLimit", 1)
                            .put("duration", duration)
                            .put("onMiss", "skip")
                            .put("failure", "skip")
                    }
                    if (dualActionNodes && hasImage) {
                        // 保存为片段时成对生成：主节点保持启用，备用节点置为禁用。
                        if (preferImage) {
                            nodes.put(node("record_${number}_action", "waitClick", title, waitClickProps(), enabled = true))
                            nodes.put(node("record_${number}_action_alt", "click", title, clickProps(), enabled = false))
                        } else {
                            nodes.put(node("record_${number}_action", "click", title, clickProps(), enabled = true))
                            nodes.put(node("record_${number}_action_alt", "waitClick", title, waitClickProps(), enabled = false))
                        }
                    } else if (preferImage) {
                        nodes.put(node("record_${number}_action", "waitClick", title, waitClickProps()))
                    } else {
                        nodes.put(node("record_${number}_action", "click", title, clickProps()))
                    }
                }
                RecordedOperation.Kind.SWIPE -> {
                    val duration = step.durationMs.coerceIn(1, 60_000)
                    if (isStraightSwipe(step.points)) {
                        val start = step.points.first()
                        val end = step.points.last()
                        val props = JSONObject()
                            .put("x", start.x)
                            .put("y", start.y)
                            .put("endX", end.x)
                            .put("endY", end.y)
                            .put("duration", duration)
                            .put("failure", "skip")
                        nodes.put(node("record_${number}_action", "swipe", "第${number}步 滑动", props))
                    } else {
                        // 多段折线滑动保留完整轨迹，使用与脚本 gesture API 对应的流程模块。
                        val points = JSONArray()
                        step.points.forEach { points.put(JSONArray().put(it.x).put(it.y)) }
                        val props = JSONObject()
                            .put("points", points)
                            .put("duration", duration)
                            .put("failure", "skip")
                        nodes.put(node("record_${number}_action", "gesture", "第${number}步 滑动", props))
                    }
                }
            }
        }
        // 末尾等待独立成节点，坐标模式与图片模式都会在最后一次操作后执行。
        if (steps.isNotEmpty() && trailingDelayMs > 0) {
            nodes.put(waitNode("record_end_wait", trailingDelayMs))
        }
        return JSONObject()
            .put("schemaVersion", 1)
            .put("globalCount", 1)
            .put("nodes", nodes)
    }

    private fun node(
        id: String,
        type: String,
        title: String,
        props: JSONObject,
        enabled: Boolean = true
    ): JSONObject =
        JSONObject()
            .put("id", id)
            .put("type", type)
            .put("title", title)
            .put("enabled", enabled)
            .put("props", props)

    /** 触摸采样会包含大量历史点，近似直线的滑动仍转成更易编辑的 swipe 节点。 */
    private fun isStraightSwipe(points: List<RecordedPoint>): Boolean {
        if (points.size <= 2) return true
        val first = points.first()
        val last = points.last()
        val dx = (last.x - first.x).toDouble()
        val dy = (last.y - first.y).toDouble()
        val length = kotlin.math.hypot(dx, dy)
        if (length < 1.0) return false
        val tolerance = 16.0
        return points.all { point ->
            val cross = kotlin.math.abs(dx * (point.y - first.y) - dy * (point.x - first.x))
            cross / length <= tolerance
        }
    }

    private fun waitNode(id: String, durationMs: Long): JSONObject =
        node(id, "wait", "等待", JSONObject().put("duration", durationMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()))

    private fun pageRegion(
        point: RecordedPoint,
        width: Int,
        height: Int,
        searchRegionWidth: Int,
        searchRegionHeight: Int
    ): RecordedCrop = if (width > 0 && height > 0) {
        RecordedCrop.around(point, searchRegionWidth, searchRegionHeight, width, height)
    } else {
        RecordedCrop(0, 0, searchRegionWidth.coerceAtLeast(1), searchRegionHeight.coerceAtLeast(1))
    }

    private fun regionText(region: RecordedCrop): String =
        "[${region.left}, ${region.top}, ${region.width}, ${region.height}]"
}
