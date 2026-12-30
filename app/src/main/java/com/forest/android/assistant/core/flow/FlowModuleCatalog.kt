package com.forest.android.assistant.core.flow

import org.json.JSONArray
import org.json.JSONObject

/** 原生流程编辑器可添加的模块及其默认参数；字段与 Web 编辑器保持一致。 */
object FlowModuleCatalog {

    enum class Category(val label: String) {
        COMMON("常用动作"),
        CONTROL("流程控制"),
        SCREEN("屏幕识别")
    }

    data class Definition(
        val key: String,
        val type: String,
        val mode: String?,
        val label: String,
        val description: String,
        val category: Category,
        val container: Boolean = false
    )

    val all: List<Definition> = listOf(
        Definition("click", "click", null, "点击", "按坐标点击屏幕", Category.COMMON),
        Definition("swipe", "swipe", null, "滑动", "从起点滑到终点", Category.COMMON),
        Definition("gesture", "gesture", null, "轨迹手势", "按轨迹点滑动", Category.COMMON),
        Definition("repeatClick", "repeatClick", null, "连续点击", "同一位置点击多次", Category.COMMON),
        Definition("wait", "wait", null, "等待", "停留指定时间", Category.COMMON),
        Definition("log", "log", null, "记录日志", "输出运行信息", Category.COMMON),
        Definition("toastLog", "toastLog", null, "弹窗提示", "屏幕显示短提示", Category.COMMON),

        Definition("sequence", "sequence", null, "顺序组", "整组按序执行", Category.CONTROL, true),
        Definition("repeat:count", "repeat", "count", "固定循环", "重复指定次数", Category.CONTROL, true),
        Definition("repeat:while", "repeat", "while", "条件循环", "条件成立时执行", Category.CONTROL, true),
        Definition("repeat:until", "repeat", "until", "直到满足", "满足条件后退出", Category.CONTROL, true),
        Definition("repeat:forever", "repeat", "forever", "持续循环", "直到跳出或停止", Category.CONTROL, true),
        Definition("condition", "condition", null, "条件分支", "如果 / 否则", Category.CONTROL, true),
        Definition("imageSwitch", "imageSwitch", null, "图片分支", "按命中的图片分支", Category.CONTROL, true),
        Definition("anchor", "anchor", null, "锚点", "失败跳转的目标标记", Category.CONTROL),
        Definition("onError", "onError", null, "异常兜底", "出错时执行兜底步骤", Category.CONTROL, true),
        Definition("break", "break", null, "退出循环", "跳出最近一层循环", Category.CONTROL),
        Definition("continue", "continue", null, "进入下一轮", "跳过本轮余下步骤", Category.CONTROL),
        Definition("endRound", "endRound", null, "结束本轮", "完成当前整任务轮次", Category.CONTROL),
        Definition("pause", "pause", null, "暂停运行", "暂停等待手动继续", Category.CONTROL),
        Definition("stop", "stop", null, "停止运行", "终止后续任务", Category.CONTROL),

        Definition("image", "image", null, "找图", "匹配图片并返回位置", Category.SCREEN),
        Definition("imageNearCenter", "imageNearCenter", null, "找图（近中心）", "多个命中时取最靠近屏幕中心的一个", Category.SCREEN),
        Definition("imageStreak", "imageStreak", null, "连续找图", "按间隔连续多次均看到图片才算命中", Category.SCREEN),
        Definition("waitClick", "waitClick", null, "等图点击", "图片出现后点击", Category.SCREEN),
        Definition("text", "text", null, "找字", "匹配文字并返回位置", Category.SCREEN),
        Definition("waitCondition", "waitCondition", null, "等待条件成立", "条件满足后继续", Category.SCREEN),
        Definition("waitImageAppear", "waitImageAppear", null, "等待图片出现", "图片出现后继续", Category.SCREEN),
        Definition("waitImageGone", "waitImageGone", null, "等待图片消失", "图片消失后继续", Category.SCREEN),
        Definition("waitImageAppearGone", "waitImageAppearGone", null, "等图出现再消失", "先在限时内等图片出现，出现后再等它消失", Category.SCREEN),
        Definition("waitStable", "waitStable", null, "等待界面稳定", "画面停止变化后继续", Category.SCREEN),
        Definition("multiImage", "multiImage", null, "多图匹配", "任一或全部命中", Category.SCREEN),
        Definition("dialogClear", "dialogClear", null, "弹窗清理", "循环点掉一组弹窗", Category.SCREEN),
        Definition("waitEvent", "waitEvent", null, "长等待", "固定时长或等图", Category.SCREEN)
    )

    val byKey: Map<String, Definition> = all.associateBy { it.key }

    fun categoryOf(type: String): Category = all.firstOrNull { it.type == type }?.category ?: Category.CONTROL

    /** 按照 Web 编辑器的默认值创建节点，保证新节点可被编译器直接接受。 */
    fun create(definition: Definition): JSONObject {
        val props = JSONObject().put("failure", "skip")
        val node = JSONObject()
            .put("id", FlowDocument.newId())
            .put("type", definition.type)
            .put("title", definition.label)
            .put("enabled", true)
            .put("props", props)
        when (definition.type) {
            "click" -> props.put("x", 960).put("y", 540).put("duration", 50)
            "swipe" -> props.put("x", 960).put("y", 800).put("endX", 960).put("endY", 300).put("duration", 300)
            "gesture" -> props.put(
                "points",
                JSONArray()
                    .put(JSONArray().put(960).put(800))
                    .put(JSONArray().put(960).put(300))
            ).put("duration", 300)
            "repeatClick" -> props.put("x", 960).put("y", 540).put("count", 3)
                .put("interval", 300).put("jitter", 0).put("duration", 50)
            "wait" -> props.put("duration", 1000)
            "log" -> props.put("text", "流程运行完成").put("level", "info")
            "toastLog" -> props.put("text", "流程运行完成")
            "sequence" -> node.put("children", JSONArray())
            "repeat" -> {
                props.put("mode", definition.mode ?: "count").put("count", 5).put("interval", 300)
                node.put("children", JSONArray())
            }
            "condition" -> {
                props.put("conditionKind", "image").put("conditionValue", "")
                    .put("combine", "single").put("click", false)
                    .put("offsetX", 0).put("offsetY", 0)
                node.put("then", JSONArray())
                node.put("else", JSONArray())
            }
            "imageSwitch" -> {
                props.put("timeout", 5000).put("poll", 300).put("onMiss", "continue")
                node.put("children", JSONArray().put(createSwitchCase()))
                node.put("else", JSONArray())
            }
            "image", "imageNearCenter", "waitImageAppear", "waitImageGone" -> {
                props.put("asset", "").put("threshold", 0.9)
                    .put("timeout", if (definition.type == "image" || definition.type == "imageNearCenter") 5000 else 10000)
                    .put("poll", 300)
                if (definition.type == "image" || definition.type == "imageNearCenter") {
                    props.put("onMatch", "recognize").put("onMiss", "continue").put("region", "")
                        .put("offsetX", 0).put("offsetY", 0)
                } else {
                    props.put("region", "").put("onTimeout", "skip")
                }
            }
            "imageStreak" -> {
                props.put("asset", "").put("threshold", 0.9).put("region", "")
                    .put("count", 3).put("intervalSec", 1.0).put("timeoutSec", 10.0)
                    .put("onMatch", "recognize").put("onMiss", "continue")
                    .put("offsetX", 0).put("offsetY", 0)
            }
            "waitImageAppearGone" -> {
                props.put("asset", "").put("threshold", 0.9).put("region", "")
                    .put("appearTimeoutSec", 5.0).put("goneTimeoutSec", 30.0)
                    .put("poll", 300)
                    .put("onAppearTimeout", "skip").put("onGoneTimeout", "skip")
            }
            "waitStable" -> {
                props.put("region", "").put("precision", "medium").put("diff", 0.02)
                    .put("frames", 2).put("timeout", 10000).put("poll", 200)
                    .put("onTimeout", "continue")
            }
            "text" -> props.put("text", "").put("match", "contains")
                .put("timeout", 5000).put("poll", 300)
                .put("onMatch", "recognize").put("onMiss", "continue").put("region", "")
            "waitCondition" -> {
                props.put("conditionKind", "image").put("conditionValue", "")
                    .put("combine", "single").put("timeout", 10000).put("poll", 300)
                    .put("onTimeout", "skip")
            }
            "multiImage" -> {
                props.put("images", JSONArray().put(JSONObject().put("asset", "").put("threshold", 0.9)))
                    .put("matchMode", "any").put("timeout", 5000).put("poll", 300)
                    .put("region", "").put("onMatch", "recognize").put("onMiss", "continue")
                    .put("offsetX", 0).put("offsetY", 0)
            }
            "dialogClear" -> {
                props.put("images", JSONArray().put(JSONObject().put("asset", "").put("threshold", 0.9)))
                    .put("poll", 200).put("emptyRounds", 3)
                    .put("maxDuration", 0).put("maxClicks", 0)
                    .put("afterClick", "wait").put("afterWait", 300)
                    .put("clickFailure", "skip").put("onDone", "continue")
            }
            "waitEvent" -> {
                props.put("mode", "duration").put("asset", "").put("threshold", 0.9).put("region", "")
                    .put("duration", 60000).put("poll", 1000).put("heartbeat", 30000)
                    .put("onTimeout", "continue")
            }
            "waitClick" -> {
                props.put("asset", "").put("threshold", 0.9).put("region", "")
                    .put("timeout", 10000).put("poll", 300)
                    .put("offsetX", 0).put("offsetY", 0).put("afterWait", 0)
                    .put("stable", false).put("clickRetry", 2).put("retryGap", 300)
                    .put("missLimit", 0).put("onMiss", "skip")
            }
            "anchor" -> props.put("name", "锚点1")
            "pause" -> props.put("text", "").put("toast", true)
            "onError" -> {
                props.put("mode", "stop").put("retries", 1).put("delay", 1000)
                node.put("children", JSONArray())
            }
        }
        return node
    }

    /** 图片分支的单个命中项，与 Web 的 newSwitchCase() 默认字段保持一致。 */
    fun createSwitchCase(): JSONObject = JSONObject()
        .put("id", FlowDocument.newId())
        .put("type", "switchCase")
        .put("title", "命中分支")
        .put("enabled", true)
        .put(
            "props",
            JSONObject()
                .put("asset", "")
                .put("threshold", 0.9)
                .put("region", "")
                .put("click", false)
                .put("failure", "skip")
        )
        .put("children", JSONArray())

    /** 兼容 Web 的 props 嵌套和旧数据的根字段。 */
    fun properties(node: JSONObject): JSONObject {
        val props = node.optJSONObject("props") ?: return node
        return JSONObject(props.toString()).apply {
            node.keys().forEach { key ->
                if (key != "props") put(key, node.get(key))
            }
        }
    }

    /** 返回可直接修改的 props；旧数据没有 props 时创建，并保留原有根字段。 */
    fun editableProps(node: JSONObject): JSONObject =
        node.optJSONObject("props") ?: JSONObject().also { node.put("props", it) }

    /** 写入属性；旧流程把字段放在根节点时同步镜像，避免根字段继续覆盖新值。 */
    fun putProperty(node: JSONObject, key: String, value: Any) {
        editableProps(node).put(key, value)
        if (node.has(key)) node.put(key, value)
    }

    /** 支持互相转换的 8 个叶子级找图组件类型。 */
    val convertibleImageTypes: List<String> = listOf(
        "image",
        "imageNearCenter",
        "imageStreak",
        "waitClick",
        "waitImageAppear",
        "waitImageGone",
        "waitImageAppearGone",
        "multiImage"
    )

    data class ImageConversionResult(
        val converted: Boolean,
        val fromType: String,
        val toType: String,
        val collapsedMultipleImages: Boolean = false
    )

    private val CONVERTIBLE_IMAGE_PROP_KEYS: Set<String> = setOf(
        "asset", "images", "matchMode", "threshold", "region", "timeout", "poll",
        "count", "intervalSec", "timeoutSec", "appearTimeoutSec", "goneTimeoutSec",
        "onMatch", "offsetX", "offsetY", "duration", "stable", "afterWait",
        "clickRetry", "missLimit", "retries", "retryGap",
        "onMiss", "onTimeout", "onAppearTimeout", "onGoneTimeout", "failure"
    )

    fun isConvertibleImageType(type: String): Boolean = type in convertibleImageTypes

    fun convertibleImageDefinitions(): List<Definition> = convertibleImageTypes.mapNotNull { byKey[it] }

    /**
     * 就地转换找图类节点类型，尽可能保留图片、阈值、区域、超时、轮询、偏移、重试及失败处理等通用参数。
     * 同时清理旧格式遗留在节点根层的同名字段，避免根字段覆盖新 props。
     */
    fun convertImageNode(node: JSONObject, targetType: String): ImageConversionResult {
        val sourceType = node.optString("type")
        if (!isConvertibleImageType(sourceType) || !isConvertibleImageType(targetType) || sourceType == targetType) {
            return ImageConversionResult(false, sourceType, targetType)
        }
        val src = properties(node)
        val asset: String
        val threshold: Double
        val collapsedMultiple: Boolean
        if (sourceType == "multiImage") {
            val images = src.optJSONArray("images")
            val count = images?.length() ?: 0
            var picked: JSONObject? = null
            if (images != null) {
                for (index in 0 until count) {
                    val item = images.optJSONObject(index) ?: continue
                    if (item.optString("asset").isNotBlank()) {
                        picked = item
                        break
                    }
                }
                if (picked == null && count > 0) picked = images.optJSONObject(0)
            }
            asset = picked?.optString("asset").orEmpty()
            threshold = picked?.optDouble("threshold", 0.9)
                ?.takeIf { it.isFinite() && it in 0.0..1.0 } ?: 0.9
            collapsedMultiple = count > 1
        } else {
            asset = src.optString("asset")
            threshold = src.optDouble("threshold", 0.9)
                .takeIf { it.isFinite() && it in 0.0..1.0 } ?: 0.9
            collapsedMultiple = false
        }

        val region = src.optString("region")
        val pollMs = if (sourceType == "imageStreak") {
            val intervalSec = src.optDouble("intervalSec", Double.NaN)
            if (intervalSec.isFinite() && intervalSec >= 0.05) {
                Math.round(intervalSec * 1000.0).toInt().coerceAtLeast(50)
            } else 300
        } else {
            src.optInt("poll", 300).coerceAtLeast(50)
        }

        val sourceTimeoutMs: Int? = when (sourceType) {
            "image", "imageNearCenter", "waitImageAppear", "waitImageGone", "multiImage" ->
                if (src.has("timeout")) src.optInt("timeout", -1).takeIf { it > 0 } else null
            "waitClick" ->
                if (src.has("timeout")) src.optInt("timeout", -1).takeIf { it >= 0 } else null
            "imageStreak" ->
                if (src.has("timeoutSec")) {
                    src.optDouble("timeoutSec", Double.NaN)
                        .takeIf { it.isFinite() && it >= 0.0 }
                        ?.let { Math.round(it * 1000.0).toInt() }
                } else null
            "waitImageAppearGone" -> {
                val primarySec = if (targetType == "waitImageGone") {
                    src.optDouble("goneTimeoutSec", Double.NaN)
                        .takeIf { it.isFinite() && it > 0.0 }
                        ?: src.optDouble("appearTimeoutSec", Double.NaN)
                } else {
                    src.optDouble("appearTimeoutSec", Double.NaN)
                }
                primarySec.takeIf { it.isFinite() && it > 0.0 }?.let { Math.round(it * 1000.0).toInt() }
            }
            else -> null
        }

        val hasRetries = src.has("retries")
        val retries = src.optInt("retries", 0).coerceIn(0, 5)
        val hasRetryGap = src.has("retryGap")
        val retryGap = src.optInt("retryGap", if (targetType == "waitClick") 300 else 500).coerceAtLeast(50)

        val onMatch = when (sourceType) {
            "waitClick" -> "click"
            "image", "imageNearCenter", "imageStreak", "multiImage" ->
                src.optString("onMatch", "recognize").takeIf { it == "recognize" || it == "click" } ?: "recognize"
            else -> "recognize"
        }
        val offsetX = src.optInt("offsetX", 0).coerceIn(-2000, 2000)
        val offsetY = src.optInt("offsetY", 0).coerceIn(-2000, 2000)
        val clickFailure = src.optString("failure", "skip").ifBlank { "skip" }
        val waitClickFailure = if (clickFailure in setOf("stop", "skip", "pause", "pause_retry")) clickFailure else "skip"

        val missPlan: String? = when (sourceType) {
            "image", "imageNearCenter", "imageStreak", "waitClick", "multiImage" ->
                src.optString("onMiss").takeIf { it.isNotBlank() }
            "waitImageAppear", "waitImageGone" ->
                src.optString("onTimeout").takeIf { it.isNotBlank() }
            "waitImageAppearGone" ->
                (if (targetType == "waitImageGone") src.optString("onGoneTimeout") else src.optString("onAppearTimeout"))
                    .takeIf { it.isNotBlank() }
            else -> null
        }

        fun msToSec(ms: Int, minSec: Double, maxSec: Double): Double =
            java.math.BigDecimal.valueOf(ms.toLong())
                .divide(java.math.BigDecimal(1000))
                .toDouble()
                .coerceIn(minSec, maxSec)

        val targetDef = byKey.getValue(targetType)
        val nextProps = create(targetDef).getJSONObject("props")
        nextProps.put("region", region)
        if (hasRetries) nextProps.put("retries", retries)
        if (hasRetryGap) nextProps.put("retryGap", retryGap)

        when (targetType) {
            "image", "imageNearCenter" -> {
                nextProps.put("asset", asset)
                    .put("threshold", threshold)
                    .put("timeout", sourceTimeoutMs?.takeIf { it > 0 } ?: 5000)
                    .put("poll", pollMs)
                    .put("onMatch", onMatch)
                    .put("offsetX", offsetX)
                    .put("offsetY", offsetY)
                    .put("onMiss", missPlan ?: "continue")
                    .put("failure", clickFailure)
            }
            "imageStreak" -> {
                nextProps.put("asset", asset)
                    .put("threshold", threshold)
                    .put("intervalSec", msToSec(pollMs, 0.05, 3600.0))
                    .put(
                        "timeoutSec",
                        when {
                            sourceTimeoutMs == null -> 10.0
                            sourceTimeoutMs == 0 -> 0.0
                            else -> msToSec(sourceTimeoutMs, 0.05, 86400.0)
                        }
                    )
                    .put("onMatch", onMatch)
                    .put("offsetX", offsetX)
                    .put("offsetY", offsetY)
                    .put("onMiss", missPlan ?: "continue")
                    .put("failure", clickFailure)
            }
            "waitClick" -> {
                nextProps.put("asset", asset)
                    .put("threshold", threshold)
                    .put("timeout", sourceTimeoutMs ?: 10000)
                    .put("poll", pollMs)
                    .put("offsetX", offsetX)
                    .put("offsetY", offsetY)
                    .put("onMiss", missPlan ?: "skip")
                    .put("failure", waitClickFailure)
            }
            "waitImageAppear", "waitImageGone" -> {
                nextProps.put("asset", asset)
                    .put("threshold", threshold)
                    .put("timeout", sourceTimeoutMs?.takeIf { it > 0 } ?: 10000)
                    .put("poll", pollMs)
                    .put("onTimeout", missPlan ?: "skip")
            }
            "waitImageAppearGone" -> {
                nextProps.put("asset", asset)
                    .put("threshold", threshold)
                    .put("poll", pollMs)
                if (sourceType == "waitImageGone") {
                    nextProps.put("appearTimeoutSec", 5.0)
                        .put("goneTimeoutSec", sourceTimeoutMs?.takeIf { it > 0 }?.let { msToSec(it, 0.0, 86400.0) } ?: 30.0)
                        .put("onAppearTimeout", "skip")
                        .put("onGoneTimeout", missPlan ?: "skip")
                } else {
                    nextProps.put("appearTimeoutSec", sourceTimeoutMs?.takeIf { it > 0 }?.let { msToSec(it, 0.05, 86400.0) } ?: 5.0)
                        .put("goneTimeoutSec", 30.0)
                        .put("onAppearTimeout", missPlan ?: "skip")
                        .put("onGoneTimeout", "skip")
                }
            }
            "multiImage" -> {
                nextProps.put(
                    "images",
                    JSONArray().put(JSONObject().put("asset", asset).put("threshold", threshold))
                )
                    .put("matchMode", "any")
                    .put("timeout", sourceTimeoutMs?.takeIf { it > 0 } ?: 5000)
                    .put("poll", pollMs)
                    .put("onMatch", onMatch)
                    .put("offsetX", offsetX)
                    .put("offsetY", offsetY)
                    .put("onMiss", missPlan ?: "continue")
                    .put("failure", clickFailure)
            }
        }

        CONVERTIBLE_IMAGE_PROP_KEYS.forEach { key -> node.remove(key) }
        val currentTitle = node.optString("title").trim()
        val sourceDefaultLabel = byKey[sourceType]?.label
        if (currentTitle.isBlank() || currentTitle == sourceType || currentTitle == sourceDefaultLabel) {
            node.put("title", targetDef.label)
        }
        node.put("type", targetType)
        node.put("props", nextProps)
        return ImageConversionResult(
            converted = true,
            fromType = sourceType,
            toType = targetType,
            collapsedMultipleImages = collapsedMultiple && targetType != "multiImage"
        )
    }

    fun displayName(node: JSONObject): String {
        val type = node.optString("type")
        val props = properties(node)
        return when (type) {
            "switchCase" -> "命中分支 - " + imageLabel(props.optString("asset"))
            "anchor" -> "锚点 - " + props.optString("name").ifBlank { "未命名" }
            "onError" -> "异常兜底 - " + when (props.optString("mode", "stop")) {
                "restart" -> "出错后重跑"
                "pause" -> "出错后暂停"
                else -> "出错后停止"
            }
            "gesture" -> "轨迹手势"
            "repeat" -> {
                val key = when (props.optString("mode", "count")) {
                    "while" -> "repeat:while"
                    "until" -> "repeat:until"
                    "forever" -> "repeat:forever"
                    else -> "repeat:count"
                }
                byKey[key]?.label ?: "循环"
            }
            else -> byKey.values.firstOrNull { it.type == type }?.label ?: type
        }
    }

    fun summary(node: JSONObject): String {
        val type = node.optString("type")
        val props = properties(node)
        val children = node.optJSONArray("children")?.length() ?: 0
        return when (type) {
            "sequence" -> "$children 个直接子步骤 · 按序执行"
            "repeat" -> when (props.optString("mode", "count")) {
                "count" -> "固定 ${props.optInt("count", 5)} 次 · 轮间隔 ${props.optInt("interval", 0)} ms"
                "while" -> "条件成立时执行 · ${props.optInt("interval", 0)} ms 轮间隔"
                "until" -> "满足条件后退出 · ${props.optInt("interval", 0)} ms 轮间隔"
                else -> "持续循环 · 直到跳出或手动停止"
            }
            "click" -> "X ${props.optInt("x", 0)} · Y ${props.optInt("y", 0)} · 按下 ${props.optInt("duration", 50)} ms"
            "swipe" -> "(${props.optInt("x", 0)}, ${props.optInt("y", 0)}) → (${props.optInt("endX", 0)}, ${props.optInt("endY", 0)})"
            // 录制生成的多段滑动会保存完整轨迹点；原生暂只读展示，Web 可编辑。
            "gesture" -> "${props.optJSONArray("points")?.length() ?: 0} 个轨迹点 · ${props.optInt("duration", 300)} ms"
            "wait" -> "${props.optInt("duration", 1000)} ms"
            "log" -> props.optString("text").ifBlank { "输出运行信息" }
            "toastLog" -> props.optString("text").ifBlank { "弹窗提示" }
            "condition" -> conditionSummary(props) +
                if (props.optString("combine", "single") == "single" && props.optBoolean("click", false))
                    " · 命中后点击" + clickOffsetSummary(props) else ""
            "waitCondition" -> conditionSummary(props) + " · 超时 ${props.optInt("timeout", 10000)} ms"
            "image" -> imageLabel(props.optString("asset")) + " · " +
                if (props.optString("onMatch", "recognize") == "click") "命中后点击" + clickOffsetSummary(props) else "仅识别"
            "imageNearCenter" -> imageLabel(props.optString("asset")) + " · 取离屏幕中心最近 · " +
                if (props.optString("onMatch", "recognize") == "click") "命中后点击" + clickOffsetSummary(props) else "仅识别"
            "imageStreak" -> {
                val count = props.optInt("count", 3)
                val interval = formatSeconds(props.optDouble("intervalSec", 1.0))
                val timeout = props.optDouble("timeoutSec", 10.0)
                val timeoutText = if (timeout > 0.0) "最长 ${formatSeconds(timeout)} 秒" else "不限时"
                val matchText = if (props.optString("onMatch", "recognize") == "click") {
                    "命中后点击" + clickOffsetSummary(props)
                } else "仅识别"
                "${imageLabel(props.optString("asset"))} · 连续 $count 次（间隔 $interval 秒 · $timeoutText）· $matchText"
            }
            "text" -> "查找「${props.optString("text").ifBlank { "未填写" }}」 · " +
                if (props.optString("onMatch", "recognize") == "click") "命中后点击" else "仅识别"
            "waitImageAppear" -> imageLabel(props.optString("asset")) + " · 出现后继续"
            "waitImageGone" -> imageLabel(props.optString("asset")) + " · 消失后继续"
            "waitImageAppearGone" -> {
                val appear = formatSeconds(props.optDouble("appearTimeoutSec", 5.0))
                val gone = props.optDouble("goneTimeoutSec", 30.0)
                val goneText = if (gone > 0.0) "最长 ${formatSeconds(gone)} 秒" else "不限时"
                "${imageLabel(props.optString("asset"))} · $appear 秒内出现后再等消失（$goneText）"
            }
            "multiImage" -> {
                val count = props.optJSONArray("images")?.length() ?: 0
                "$count 张图片 · " + (if (props.optString("matchMode", "any") == "all") "全部存在" else "任一命中") +
                    (if (props.optString("onMatch", "recognize") == "click") " · 命中后点击" + clickOffsetSummary(props) else "")
            }
            "waitClick" -> imageLabel(props.optString("asset")) + " · 最长 ${props.optInt("timeout", 10000)} ms" +
                (if (props.optBoolean("stable", false)) " · 点击后等稳定" else "") +
                (if (props.has("duration")) " · 按下 ${props.optInt("duration", 50)} ms" else "")
            "repeatClick" -> "连点 ${props.optInt("count", 3)} 次 · X ${props.optInt("x", 0)} / Y ${props.optInt("y", 0)}"
            "anchor" -> "跳转目标：${props.optString("name").ifBlank { "未命名" }}"
            "onError" -> when (props.optString("mode", "stop")) {
                "restart" -> "出错时执行 $children 个步骤后重跑 ${props.optInt("retries", 1)} 次"
                "pause" -> "出错时执行 $children 个步骤后暂停（继续后重跑 ${props.optInt("retries", 1)} 次）"
                else -> "出错时执行 $children 个步骤后停止"
            }
            "pause" -> props.optString("text").ifBlank { "暂停任务，点击继续后往下执行" }
            "stop" -> "停止当前任务与剩余队列"
            "continue" -> "跳过本轮余下步骤"
            "break" -> "退出最近一层循环"
            "endRound" -> "完成当前整任务轮次"
            // 暂缓模块沿用 Web 摘要，保证只读查看时仍能辨认。
            "waitStable" -> {
                val timeout = props.optInt("timeout", 10000)
                if (timeout > 0) "画面稳定 · 最长 $timeout ms" else "画面稳定 · 一直等待"
            }
            "imageSwitch" -> {
                val caseArray = node.optJSONArray("children")
                val caseCount = (0 until (caseArray?.length() ?: 0)).count {
                    caseArray?.optJSONObject(it)?.optString("type") == "switchCase"
                }
                "$caseCount 个命中分支 · 超时 ${props.optInt("timeout", 5000)} ms"
            }
            "dialogClear" -> "${props.optJSONArray("images")?.length() ?: 0} 张弹窗图片 · 连续 ${props.optInt("emptyRounds", 3)} 轮无命中结束"
            "waitEvent" -> when (props.optString("mode", "duration")) {
                "imageAppear" -> imageLabel(props.optString("asset")) + " · 出现后继续"
                "imageGone" -> imageLabel(props.optString("asset")) + " · 消失后继续"
                "forever" -> "一直等待到停止"
                else -> "等待 ${props.optInt("duration", 60000)} ms"
            }
            "switchCase" -> imageLabel(props.optString("asset")) +
                if (props.optBoolean("click", false)) " · 命中后点击" else ""
            else -> "App 暂不支持此模块"
        }
    }

    /** 原生编辑器当前完整支持的参数模块。 */
    fun supported(type: String): Boolean = type in setOf(
        "click", "swipe", "gesture", "wait", "log", "toastLog", "repeatClick", "sequence", "repeat", "condition",
        "imageSwitch", "switchCase", "break", "continue", "endRound", "pause", "stop", "anchor", "onError",
        "image", "imageNearCenter", "imageStreak", "text", "waitCondition", "waitImageAppear", "waitImageGone",
        "waitImageAppearGone", "waitStable", "waitClick", "multiImage", "dialogClear", "waitEvent"
    )

    /** 格式化轨迹点数组为 "x1,y1; x2,y2"。 */
    fun formatGesturePoints(points: JSONArray?): String {
        if (points == null) return ""
        return (0 until points.length()).mapNotNull { index ->
            val point = points.optJSONArray(index) ?: return@mapNotNull null
            if (point.length() < 2) return@mapNotNull null
            "${point.optInt(0)},${point.optInt(1)}"
        }.joinToString("; ")
    }

    /** 解析轨迹点文本；支持中英文分号/换行分隔点位，支持中英文逗号/空格分隔 X/Y。 */
    fun parseGesturePoints(raw: String): JSONArray? {
        val parts = raw.split(Regex("[;；\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size !in 2..256) return null
        val result = JSONArray()
        for (part in parts) {
            val values = part.split(Regex("[,，\\s]+")).filter { it.isNotEmpty() }.map { it.toDoubleOrNull() }
            if (values.size < 2) return null
            val rawX = values[0] ?: return null
            val rawY = values[1] ?: return null
            if (!rawX.isFinite() || !rawY.isFinite() || rawX < 0.0 || rawY < 0.0) return null
            if (rawX > Int.MAX_VALUE || rawY > Int.MAX_VALUE) return null
            val x = Math.round(rawX).toInt()
            val y = Math.round(rawY).toInt()
            if (x < 0 || y < 0) return null
            result.put(JSONArray().put(x).put(y))
        }
        return result
    }

    /** 将 0..1 比例转为无浮点尾差的百分比文本（例如 0.02 -> "2"）。 */
    fun formatPercent(fraction: Double): String {
        if (!fraction.isFinite() || fraction <= 0.0) return "0"
        return java.math.BigDecimal.valueOf(fraction)
            .multiply(java.math.BigDecimal(100))
            .stripTrailingZeros()
            .toPlainString()
    }

    /** 格式化秒数：整数去除小数点，小数去除尾零。 */
    fun formatSeconds(value: Double): String {
        if (!value.isFinite() || value == 0.0) return "0"
        return if (value % 1.0 == 0.0) value.toLong().toString()
        else java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    }

    fun conditionSummary(props: JSONObject): String {
        val first = when (props.optString("conditionKind", "image")) {
            "text" -> "文字「${props.optString("conditionValue").ifBlank { "未填写" }}」"
            else -> "图片「${imageLabel(props.optString("conditionValue"))}」"
        }
        return when (props.optString("combine", "single")) {
            "not" -> "不满足 $first"
            "all" -> "$first 且第二项条件"
            "any" -> "$first 或第二项条件"
            else -> first
        }
    }

    private fun clickOffsetSummary(props: JSONObject): String {
        val x = props.optInt("offsetX", 0)
        val y = props.optInt("offsetY", 0)
        return if (x != 0 || y != 0) " · 偏移 $x,$y" else ""
    }

    private fun imageLabel(raw: String): String {
        val name = raw.replace('\\', '/').removePrefix("images/")
        return name.ifBlank { "未选择图片" }
    }
}
