package com.forest.android.assistant.core.flow

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowDocumentTest {

    private fun node(id: String, type: String, props: JSONObject = JSONObject()): JSONObject =
        JSONObject().put("id", id).put("type", type).put("title", type).put("enabled", true).put("props", props)

    private fun document(vararg nodes: JSONObject): String =
        JSONObject().put("schemaVersion", 1).put("nodes", JSONArray(nodes.toList())).toString(2)

    @Test
    fun roundTripPreservesUnknownNodesAndFields() {
        val source = JSONObject()
            .put("schemaVersion", 1)
            .put("globalCount", 3)
            .put("futureDocumentField", "keep-me")
            .put("nodes", JSONArray().put(
                JSONObject().put("id", "future1").put("type", "futureModule")
                    .put("title", "未来模块").put("enabled", true)
                    .put("props", JSONObject().put("unknownProp", 42).put("nested", JSONObject().put("a", "b")))
            ))
        val document = FlowDocument.parse(source.toString())
        document.setTitle("future1", "改名后")

        val reparsed = JSONObject(document.serialize())
        assertEquals("keep-me", reparsed.getString("futureDocumentField"))
        assertEquals(3, reparsed.getInt("globalCount"))
        val node = reparsed.getJSONArray("nodes").getJSONObject(0)
        assertEquals("futureModule", node.getString("type"))
        assertEquals("改名后", node.getString("title"))
        assertEquals(42, node.getJSONObject("props").getInt("unknownProp"))
        assertEquals("b", node.getJSONObject("props").getJSONObject("nested").getString("a"))
    }

    @Test
    fun insertsMovesAndRemovesNodes() {
        val document = FlowDocument.parse(document())
        val first = node("click1", "click", JSONObject().put("x", 1).put("y", 2))
        val second = node("wait1", "wait", JSONObject().put("duration", 100))
        document.insert(null, "children", 0, first)
        document.insert(null, "children", 1, second)

        assertTrue(document.move("wait1", -1))
        assertEquals("wait1", document.nodes.getJSONObject(0).getString("id"))
        assertTrue(document.move("wait1", 1))
        assertEquals("wait1", document.nodes.getJSONObject(1).getString("id"))

        val removed = document.remove("click1")
        assertNotNull(removed)
        assertEquals(1, document.nodes.length())
        assertEquals(1, document.stepCount())
    }

    @Test
    fun insertsSnippetBatchWithFreshIdsAndKeepsSourceUntouched() {
        val document = FlowDocument.parse(document(
            JSONObject().put("id", "existing").put("type", "wait").put("props", JSONObject().put("duration", 10))
        ))
        val source = JSONArray()
            .put(node("same", "click", JSONObject().put("x", 1).put("y", 2)))
            .put(JSONObject().put("id", "seq").put("type", "sequence").put("props", JSONObject())
                .put("children", JSONArray().put(node("same", "wait"))))
        val inserted = document.insertAll(null, "children", 0, source)

        assertEquals(2, inserted.size)
        assertEquals(3, document.nodes.length())
        assertNotEquals("same", inserted[0].node.getString("id"))
        assertNotEquals("seq", inserted[1].node.getString("id"))
        val copiedChild = inserted[1].node.getJSONArray("children").getJSONObject(0)
        assertNotEquals("same", copiedChild.getString("id"))
        // 片段源 JSON 不被就地改写，便于同一片段重复插入。
        assertEquals("same", source.getJSONObject(0).getString("id"))
        document.validate()
    }

    @Test
    fun supportsMovingIntoContainersButRejectsOwnDescendant() {
        val document = FlowDocument.parse(JSONObject()
            .put("schemaVersion", 1)
            .put("nodes", JSONArray().put(
                JSONObject().put("id", "seq").put("type", "sequence").put("title", "组")
                    .put("children", JSONArray().put(node("child", "log")))
            ))
            .toString())
        val moved = node("click1", "click")
        document.insert(null, "children", 1, moved)

        assertTrue(document.moveTo("click1", "seq", "children", 1))
        assertEquals(2, document.find("seq")!!.node.getJSONArray("children").length())
        assertEquals(1, document.nodes.length())

        assertFalse(document.moveTo("seq", "seq", "children", 0))
        // 子节点也不能作为父容器接受自己的祖先。
        assertFalse(document.moveTo("seq", "child", "children", 0))
        assertTrue(document.find("child") != null)
    }

    @Test
    fun duplicateRegeneratesIdsForWholeSubtree() {
        val document = FlowDocument.parse(document(
            JSONObject().put("id", "repeat1").put("type", "repeat")
                .put("props", JSONObject().put("mode", "count").put("count", 2))
                .put("children", JSONArray().put(node("child1", "wait")))
        ))
        val copy = document.duplicate("repeat1")
        assertNotNull(copy)
        val copied = copy!!.node
        assertNotEquals("repeat1", copied.getString("id"))
        assertNotEquals("child1", copied.getJSONArray("children").getJSONObject(0).getString("id"))
        assertEquals(2, document.nodes.length())
        assertEquals(1, document.find("repeat1")!!.node.getJSONArray("children").length())
        assertEquals(1, copied.getJSONArray("children").length())
    }

    @Test
    fun offersContainerStartAndEndTargets() {
        val document = FlowDocument.parse(document(
            JSONObject().put("id", "seq").put("type", "sequence").put("title", "组")
                .put("children", JSONArray().put(node("child", "log")))
        ))

        val targets = document.containerTargets()
        assertTrue(targets.any { it.label == "主流程开头" && it.index == 0 })
        assertTrue(targets.any { it.label == "顺序组「组」开头" && it.index == 0 })
        assertTrue(targets.any { it.label == "顺序组「组」末尾" && it.index == 1 })
    }

    @Test
    fun movesNodeToContainerStart() {
        val document = FlowDocument.parse(document(
            JSONObject().put("id", "seq").put("type", "sequence")
                .put("children", JSONArray().put(node("child", "log")))
        ))
        document.insert(null, "children", 1, node("click1", "click"))

        assertTrue(document.moveTo("click1", "seq", "children", 0))
        val children = document.find("seq")!!.node.getJSONArray("children")
        assertEquals(2, children.length())
        assertEquals("click1", children.getJSONObject(0).getString("id"))
        assertEquals("child", children.getJSONObject(1).getString("id"))
    }

    @Test
    fun collectsImageNamesAcrossSupportedAndUnsupportedModules() {
        val images = JSONArray()
            .put(JSONObject().put("asset", "a.png"))
            .put(JSONObject().put("asset", "images/b.png"))
        val document = FlowDocument.parse(document(
            node("img", "image", JSONObject().put("asset", "images/one.png")),
            node("multi", "multiImage", JSONObject().put("images", images)),
            node("cond", "condition", JSONObject()
                .put("conditionKind", "image").put("conditionValue", "two.png")
                .put("combine", "all").put("secondKind", "image").put("secondValue", "images/three.png")),
            node("future", "futureModule", JSONObject().put("asset", "ignored.png"))
        ))

        assertEquals(setOf("one.png", "a.png", "b.png", "two.png", "three.png"), document.imageNames())
    }

    @Test
    fun enforcesInsertRulesForSpecialAndLoopModules() {
        val document = FlowDocument.parse(document(
            JSONObject().put("id", "loop").put("type", "repeat")
                .put("props", JSONObject().put("mode", "count").put("count", 2))
                .put("children", JSONArray())
        ))
        assertTrue(document.canInsert("anchor", null, "children"))
        assertFalse(document.canInsert("anchor", "loop", "children"))
        assertFalse(document.canInsert("break", null, "children"))
        assertTrue(document.canInsert("break", "loop", "children"))
        assertTrue(document.canInsert("onError", null, "children"))

        document.insert(null, "children", 0, node("err", "onError"))
        assertFalse(document.canInsert("onError", null, "children"))
    }

    @Test
    fun validatesDragMovesAcrossContainers() {
        val condition = JSONObject().put("id", "cond").put("type", "condition")
            .put("props", JSONObject().put("conditionKind", "image").put("conditionValue", "a.png"))
            .put("then", JSONArray()).put("else", JSONArray())
        val imageSwitch = JSONObject().put("id", "sw").put("type", "imageSwitch")
            .put("props", JSONObject())
            .put("children", JSONArray().put(JSONObject().put("id", "case1").put("type", "switchCase")
                .put("props", JSONObject()).put("children", JSONArray())))
            .put("else", JSONArray())
        val document = FlowDocument.parse(document(
            node("seq", "sequence").put("children", JSONArray().put(node("child", "wait"))),
            JSONObject().put("id", "loop").put("type", "repeat")
                .put("props", JSONObject().put("mode", "count").put("count", 2))
                .put("children", JSONArray().put(node("brk", "break"))),
            node("err", "onError").put("children", JSONArray()),
            condition,
            imageSwitch
        ))

        // 同层与跨容器移动都允许，但不能移入自身子树。
        assertTrue(document.canMoveTo("child", null, "children"))
        assertTrue(document.canMoveTo("child", "seq", "children"))
        assertTrue(document.canMoveTo("child", "cond", "then"))
        assertFalse(document.canMoveTo("seq", "child", "children"))
        assertTrue(document.moveTo("child", "cond", "then", 0))
        assertEquals(1, document.find("cond")!!.node.getJSONArray("then").length())

        // 退出循环/进入下一轮只能放在循环内；switchCase 只能留在图片分支的命中项列表。
        assertFalse(document.canMoveTo("brk", null, "children"))
        assertTrue(document.canMoveTo("brk", "loop", "children"))
        assertFalse(document.canMoveTo("brk", "seq", "children"))
        assertFalse(document.canMoveTo("case1", null, "children"))
        assertTrue(document.canMoveTo("case1", "sw", "children"))
        assertFalse(document.canMoveTo("brk", "sw", "children"))

        // 锚点、异常兜底只能位于主流程顶层，已在顶层的异常兜底允许调整位置。
        assertTrue(document.canMoveTo("err", null, "children"))
        assertFalse(document.canMoveTo("err", "seq", "children"))
    }

    @Test
    fun editedDocumentStillCompiles() {
        val document = FlowDocument.parse(document())
        val click = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("click"))
        val repeat = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("repeat:count"))
        val toast = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("toastLog"))
        document.insert(null, "children", 0, toast)
        document.insert(null, "children", 0, repeat)
        document.insert(repeat.getString("id"), "children", 0, click)
        assertEquals(3, document.stepCount())
        document.validate()
        val script = FlowCompiler.compile(document.json)
        assertTrue(script.contains("click(960, 540, 50)"))
        assertTrue(script.contains("toastLog(\"流程运行完成\");"))
    }

    @Test
    fun pauseModuleCreatesValidatesAndSummarizes() {
        val document = FlowDocument.parse(document())
        val pause = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("pause"))
        assertTrue(FlowModuleCatalog.supported("pause"))
        assertTrue(document.canInsert("pause", null, "children"))
        assertEquals("暂停任务，点击继续后往下执行", FlowModuleCatalog.summary(pause))
        FlowModuleCatalog.putProperty(pause, "text", "手动处理验证码")
        FlowModuleCatalog.putProperty(pause, "toast", false)
        assertEquals("手动处理验证码", FlowModuleCatalog.summary(pause))
        document.insert(null, "children", 0, pause)
        document.validate()
        val script = FlowCompiler.compile(document.json)
        assertTrue(script.contains("__flowPause(\"手动处理验证码\", false);"))

        val err = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("onError"))
        FlowModuleCatalog.putProperty(err, "mode", "pause")
        assertEquals("异常兜底 - 出错后暂停", FlowModuleCatalog.displayName(err))
        assertTrue(FlowModuleCatalog.summary(err).contains("暂停"))
    }

    @Test
    fun imageStreakAndAppearGoneCreateSummarizeAndCollectAssets() {
        val document = FlowDocument.parse(document())
        val streak = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("imageStreak"))
        assertTrue(FlowModuleCatalog.supported("imageStreak"))
        assertTrue(document.canInsert("imageStreak", null, "children"))
        FlowModuleCatalog.putProperty(streak, "asset", "images/target.png")
        FlowModuleCatalog.putProperty(streak, "count", 4)
        FlowModuleCatalog.putProperty(streak, "intervalSec", 0.5)
        FlowModuleCatalog.putProperty(streak, "timeoutSec", 0.0)
        FlowModuleCatalog.putProperty(streak, "onMatch", "click")
        assertEquals("target.png · 连续 4 次（间隔 0.5 秒 · 不限时）· 命中后点击", FlowModuleCatalog.summary(streak))

        val appearGone = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitImageAppearGone"))
        assertTrue(FlowModuleCatalog.supported("waitImageAppearGone"))
        assertTrue(document.canInsert("waitImageAppearGone", null, "children"))
        FlowModuleCatalog.putProperty(appearGone, "asset", "loading.png")
        FlowModuleCatalog.putProperty(appearGone, "appearTimeoutSec", 5.0)
        FlowModuleCatalog.putProperty(appearGone, "goneTimeoutSec", 0.0)
        assertEquals("loading.png · 5 秒内出现后再等消失（不限时）", FlowModuleCatalog.summary(appearGone))

        FlowModuleCatalog.putProperty(appearGone, "goneTimeoutSec", 12.5)
        assertEquals("loading.png · 5 秒内出现后再等消失（最长 12.5 秒）", FlowModuleCatalog.summary(appearGone))

        document.insert(null, "children", 0, appearGone)
        document.insert(null, "children", 0, streak)
        assertEquals(setOf("target.png", "loading.png"), document.imageNames())
        document.validate()
    }

    @Test
    fun allWebModulesAreSupportedSummarizeAndCompile() {
        listOf("gesture", "imageSwitch", "switchCase", "waitStable", "dialogClear", "waitEvent").forEach { type ->
            assertTrue("$type should be supported", FlowModuleCatalog.supported(type))
        }
        assertFalse(FlowModuleCatalog.supported("futureModule"))

        val gesture = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("gesture"))
        assertEquals("2 个轨迹点 · 300 ms", FlowModuleCatalog.summary(gesture))

        val imageSwitch = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("imageSwitch"))
        val firstCase = imageSwitch.getJSONArray("children").getJSONObject(0)
        FlowModuleCatalog.putProperty(firstCase, "asset", "a.png")
        FlowModuleCatalog.putProperty(firstCase, "click", true)
        assertEquals("a.png · 命中后点击", FlowModuleCatalog.summary(firstCase))
        val secondCase = FlowModuleCatalog.createSwitchCase()
        FlowModuleCatalog.putProperty(secondCase, "asset", "b.png")
        imageSwitch.getJSONArray("children").put(secondCase)
        assertEquals("2 个命中分支 · 超时 5000 ms", FlowModuleCatalog.summary(imageSwitch))

        val waitStable = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitStable"))
        assertEquals("画面稳定 · 最长 10000 ms", FlowModuleCatalog.summary(waitStable))
        FlowModuleCatalog.putProperty(waitStable, "timeout", 0)
        assertEquals("画面稳定 · 一直等待", FlowModuleCatalog.summary(waitStable))

        val dialogClear = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("dialogClear"))
        val dialogImages = FlowModuleCatalog.editableProps(dialogClear).getJSONArray("images")
        dialogImages.getJSONObject(0).put("asset", "close.png")
        assertEquals("1 张弹窗图片 · 连续 3 轮无命中结束", FlowModuleCatalog.summary(dialogClear))
        dialogImages.put(JSONObject().put("asset", "ok.png").put("threshold", 0.9))
        assertEquals("2 张弹窗图片 · 连续 3 轮无命中结束", FlowModuleCatalog.summary(dialogClear))

        val waitEventDuration = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitEvent"))
        assertEquals("等待 60000 ms", FlowModuleCatalog.summary(waitEventDuration))

        val waitEventImage = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitEvent"))
        FlowModuleCatalog.putProperty(waitEventImage, "mode", "imageAppear")
        FlowModuleCatalog.putProperty(waitEventImage, "asset", "ready.png")
        assertEquals("ready.png · 出现后继续", FlowModuleCatalog.summary(waitEventImage))

        val waitEventForever = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitEvent"))
        FlowModuleCatalog.putProperty(waitEventForever, "mode", "forever")
        assertEquals("一直等待到停止", FlowModuleCatalog.summary(waitEventForever))

        val doc = FlowDocument.parse(document(gesture, imageSwitch, waitStable, dialogClear, waitEventDuration, waitEventImage, waitEventForever))
        assertEquals(setOf("a.png", "b.png", "close.png", "ok.png", "ready.png"), doc.imageNames())
        doc.validate()
        val compiled = FlowCompiler.compile(doc.json)
        assertTrue(compiled.contains("gesture(300, [960, 800], [960, 300])"))
        assertTrue(compiled.contains("__flowSwitch("))
        assertTrue(compiled.contains("__flowWaitStable("))
        assertTrue(compiled.contains("__flowDialogClear("))
        assertTrue(compiled.contains("__flowWaitEvent("))
    }

    @Test
    fun gesturePointsAndPercentHelpersValidateAndFormat() {
        val parsed = FlowModuleCatalog.parseGesturePoints("960,800; 960,300")
        assertNotNull(parsed)
        assertEquals("960,800; 960,300", FlowModuleCatalog.formatGesturePoints(parsed))

        val chinese = FlowModuleCatalog.parseGesturePoints("100，200；\n300 400")
        assertNotNull(chinese)
        assertEquals("100,200; 300,400", FlowModuleCatalog.formatGesturePoints(chinese))

        assertTrue(FlowModuleCatalog.parseGesturePoints("") == null)
        assertTrue(FlowModuleCatalog.parseGesturePoints("100,200") == null)
        assertTrue(FlowModuleCatalog.parseGesturePoints("100,200; -1,50") == null)
        assertTrue(FlowModuleCatalog.parseGesturePoints("100,200; abc,def") == null)
        val tooMany = (0..256).joinToString("; ") { "$it,$it" }
        assertTrue(FlowModuleCatalog.parseGesturePoints(tooMany) == null)

        assertEquals("2", FlowModuleCatalog.formatPercent(0.02))
        assertEquals("0.5", FlowModuleCatalog.formatPercent(0.005))
        assertEquals("14", FlowModuleCatalog.formatPercent(0.14))
        assertEquals("0", FlowModuleCatalog.formatPercent(0.0))
    }

    @Test
    fun imageSwitchAndSwitchCaseEnforceInsertAndTargetRules() {
        val imageSwitch = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("imageSwitch"))
        val swId = imageSwitch.getString("id")
        val caseNode = imageSwitch.getJSONArray("children").getJSONObject(0)
        val caseId = caseNode.getString("id")
        FlowModuleCatalog.putProperty(caseNode, "asset", "btn.png")
        val doc = FlowDocument.parse(document(imageSwitch))

        assertTrue(doc.canInsert("switchCase", swId, "children"))
        assertFalse(doc.canInsert("click", swId, "children"))
        assertTrue(doc.canInsert("click", swId, "else"))
        assertTrue(doc.canInsert("click", caseId, "children"))

        val defaultTargets = doc.containerTargets()
        assertTrue(defaultTargets.any { it.parentId == caseId && it.slot == "children" && it.label == "命中分支 - btn.png开头" })
        assertFalse(defaultTargets.any { it.label.contains("「命中分支」") })

        doc.setTitle(caseId, "关闭按钮")
        val renamedTargets = doc.containerTargets()
        assertTrue(renamedTargets.any { it.parentId == caseId && it.slot == "children" && it.label == "命中分支 - btn.png「关闭按钮」开头" })
    }

    @Test
    fun allImageComponentPairsConvertAndCompileCleanly() {
        val types = FlowModuleCatalog.convertibleImageTypes
        assertEquals(8, types.size)
        var pairCount = 0
        for (from in types) {
            for (to in types) {
                if (from == to) continue
                pairCount++
                val source = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue(from))
                val originalId = source.getString("id")
                source.put("enabled", false)
                if (from == "multiImage") {
                    FlowModuleCatalog.editableProps(source).getJSONArray("images")
                        .getJSONObject(0).put("asset", "btn.png")
                } else {
                    FlowModuleCatalog.putProperty(source, "asset", "btn.png")
                }
                val doc = FlowDocument.parse(document(source))
                val result = doc.convertImageNode(originalId, to)
                assertTrue("$from -> $to should convert", result.converted)
                assertEquals(from, result.fromType)
                assertEquals(to, result.toType)

                val converted = doc.find(originalId)!!.node
                assertEquals(originalId, converted.getString("id"))
                assertEquals(to, converted.getString("type"))
                assertFalse(converted.getBoolean("enabled"))
                assertTrue("$from -> $to should retain btn.png", doc.imageNames().contains("btn.png"))

                // 启用节点后校验完整编译规则。
                converted.put("enabled", true)
                FlowCompiler.compile(doc.json)
            }
        }
        assertEquals(56, pairCount)
    }

    @Test
    fun imageConversionPreservesParamsTitlesAndSanitizesConstraints() {
        // 1. 自定义标题与全部通用参数在 image -> imageNearCenter -> imageStreak -> waitClick -> image 间往返保留
        val img = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("image"))
        val imgId = img.getString("id")
        img.put("title", "点击确认")
        FlowModuleCatalog.editableProps(img)
            .put("asset", "confirm.png")
            .put("threshold", 0.85)
            .put("region", "[0,0,500,500]")
            .put("timeout", 8000)
            .put("poll", 200)
            .put("onMatch", "click")
            .put("offsetX", 10)
            .put("offsetY", -5)
            .put("onMiss", "stop")
            .put("failure", "pause")
            .put("retries", 2)
            .put("retryGap", 400)
        val doc = FlowDocument.parse(document(img))

        assertTrue(doc.convertImageNode(imgId, "imageNearCenter").converted)
        var n = doc.find(imgId)!!.node
        var p = n.getJSONObject("props")
        assertEquals("点击确认", n.getString("title"))
        assertEquals("confirm.png", p.getString("asset"))
        assertEquals(0.85, p.getDouble("threshold"), 1e-6)
        assertEquals("[0,0,500,500]", p.getString("region"))
        assertEquals(8000, p.getInt("timeout"))
        assertEquals(200, p.getInt("poll"))
        assertEquals("click", p.getString("onMatch"))
        assertEquals(10, p.getInt("offsetX"))
        assertEquals(-5, p.getInt("offsetY"))
        assertEquals("stop", p.getString("onMiss"))
        assertEquals("pause", p.getString("failure"))
        assertEquals(2, p.getInt("retries"))
        assertEquals(400, p.getInt("retryGap"))

        assertTrue(doc.convertImageNode(imgId, "imageStreak").converted)
        n = doc.find(imgId)!!.node
        p = n.getJSONObject("props")
        assertEquals("点击确认", n.getString("title"))
        assertEquals(0.2, p.getDouble("intervalSec"), 1e-6)
        assertEquals(8.0, p.getDouble("timeoutSec"), 1e-6)
        assertEquals("click", p.getString("onMatch"))
        assertEquals("pause", p.getString("failure"))

        assertTrue(doc.convertImageNode(imgId, "waitClick").converted)
        n = doc.find(imgId)!!.node
        p = n.getJSONObject("props")
        assertEquals("点击确认", n.getString("title"))
        assertEquals(8000, p.getInt("timeout"))
        assertEquals(200, p.getInt("poll"))
        assertEquals(10, p.getInt("offsetX"))
        assertEquals(-5, p.getInt("offsetY"))
        assertEquals("stop", p.getString("onMiss"))
        assertEquals("pause", p.getString("failure"))
        assertEquals(2, p.getInt("retries"))
        assertEquals(400, p.getInt("retryGap"))

        assertTrue(doc.convertImageNode(imgId, "image").converted)
        n = doc.find(imgId)!!.node
        p = n.getJSONObject("props")
        assertEquals("点击确认", n.getString("title"))
        assertEquals("confirm.png", p.getString("asset"))
        assertEquals(0.85, p.getDouble("threshold"), 1e-6)
        assertEquals("[0,0,500,500]", p.getString("region"))
        assertEquals(8000, p.getInt("timeout"))
        assertEquals(200, p.getInt("poll"))
        assertEquals("click", p.getString("onMatch"))
        assertEquals(10, p.getInt("offsetX"))
        assertEquals(-5, p.getInt("offsetY"))
        assertEquals("stop", p.getString("onMiss"))
        assertEquals("pause", p.getString("failure"))
        assertEquals(2, p.getInt("retries"))
        assertEquals(400, p.getInt("retryGap"))

        // 2. 默认标题随目标组件更新
        val defaultImg = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("image"))
        FlowModuleCatalog.putProperty(defaultImg, "asset", "a.png")
        assertTrue(FlowModuleCatalog.convertImageNode(defaultImg, "imageNearCenter").converted)
        assertEquals("找图（近中心）", defaultImg.getString("title"))

        // 3. timeout=0 在 waitClick <-> imageStreak 保留，在 waitClick -> image 修正为 5000
        val waitClickZero = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitClick"))
        FlowModuleCatalog.editableProps(waitClickZero).put("asset", "ok.png").put("timeout", 0)
        assertTrue(FlowModuleCatalog.convertImageNode(waitClickZero, "image").converted)
        assertEquals(5000, waitClickZero.getJSONObject("props").getInt("timeout"))
        assertEquals("click", waitClickZero.getJSONObject("props").getString("onMatch"))

        val waitClickZero2 = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitClick"))
        FlowModuleCatalog.editableProps(waitClickZero2).put("asset", "ok.png").put("timeout", 0)
        assertTrue(FlowModuleCatalog.convertImageNode(waitClickZero2, "imageStreak").converted)
        assertEquals(0.0, waitClickZero2.getJSONObject("props").getDouble("timeoutSec"), 1e-6)
        assertEquals("click", waitClickZero2.getJSONObject("props").getString("onMatch"))

        assertTrue(FlowModuleCatalog.convertImageNode(waitClickZero2, "waitClick").converted)
        assertEquals(0, waitClickZero2.getJSONObject("props").getInt("timeout"))

        // 4. failure=goto:锚点1 转为 waitClick 时清洗为 skip 且可通过编译器校验
        val anchor = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("anchor"))
        FlowModuleCatalog.putProperty(anchor, "name", "锚点1")
        val gotoImg = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("image"))
        FlowModuleCatalog.editableProps(gotoImg)
            .put("asset", "go.png")
            .put("onMatch", "click")
            .put("failure", "goto:锚点1")
        val anchorDoc = FlowDocument.parse(document(anchor, gotoImg))
        assertTrue(anchorDoc.convertImageNode(gotoImg.getString("id"), "waitClick").converted)
        val convertedGoto = anchorDoc.find(gotoImg.getString("id"))!!.node
        assertEquals("skip", convertedGoto.getJSONObject("props").getString("failure"))
        FlowCompiler.compile(anchorDoc.json)

        // 5. waitImageGone <-> waitImageAppearGone 保留消失超时与超时处理
        val gone = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("waitImageGone"))
        FlowModuleCatalog.editableProps(gone)
            .put("asset", "load.png")
            .put("timeout", 15000)
            .put("onTimeout", "stop")
        assertTrue(FlowModuleCatalog.convertImageNode(gone, "waitImageAppearGone").converted)
        assertEquals(15.0, gone.getJSONObject("props").getDouble("goneTimeoutSec"), 1e-6)
        assertEquals("stop", gone.getJSONObject("props").getString("onGoneTimeout"))
        assertTrue(FlowModuleCatalog.convertImageNode(gone, "waitImageGone").converted)
        assertEquals(15000, gone.getJSONObject("props").getInt("timeout"))
        assertEquals("stop", gone.getJSONObject("props").getString("onTimeout"))

        // 6. multiImage 折叠时选取第一张非空图片并提示；单图转 multiImage 包装为单元素数组
        val multi = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("multiImage"))
        FlowModuleCatalog.editableProps(multi).put(
            "images",
            JSONArray()
                .put(JSONObject().put("asset", "").put("threshold", 0.9))
                .put(JSONObject().put("asset", "second.png").put("threshold", 0.82))
        )
        val collapseResult = FlowModuleCatalog.convertImageNode(multi, "image")
        assertTrue(collapseResult.converted)
        assertTrue(collapseResult.collapsedMultipleImages)
        assertEquals("second.png", multi.getJSONObject("props").getString("asset"))
        assertEquals(0.82, multi.getJSONObject("props").getDouble("threshold"), 1e-6)

        val wrapResult = FlowModuleCatalog.convertImageNode(multi, "multiImage")
        assertTrue(wrapResult.converted)
        assertFalse(wrapResult.collapsedMultipleImages)
        val wrappedImages = multi.getJSONObject("props").getJSONArray("images")
        assertEquals(1, wrappedImages.length())
        assertEquals("second.png", wrappedImages.getJSONObject(0).getString("asset"))
        assertEquals(0.82, wrappedImages.getJSONObject(0).getDouble("threshold"), 1e-6)

        // 7. 旧格式根字段迁移至 props 并从根节点删除
        val legacy = JSONObject()
            .put("id", "leg1")
            .put("type", "image")
            .put("title", "找图")
            .put("enabled", true)
            .put("asset", "legacy.png")
            .put("timeout", 7500)
            .put("onMatch", "click")
        assertTrue(FlowModuleCatalog.convertImageNode(legacy, "imageNearCenter").converted)
        assertFalse(legacy.has("asset"))
        assertFalse(legacy.has("timeout"))
        assertFalse(legacy.has("onMatch"))
        assertEquals("legacy.png", legacy.getJSONObject("props").getString("asset"))
        assertEquals(7500, legacy.getJSONObject("props").getInt("timeout"))
        assertEquals("click", legacy.getJSONObject("props").getString("onMatch"))

        // 8. 非找图组件与同类型转换直接拒绝且不改动原节点
        val clickNode = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("click"))
        val textNode = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("text"))
        val condNode = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("condition"))
        assertFalse(FlowModuleCatalog.convertImageNode(clickNode, "image").converted)
        assertFalse(FlowModuleCatalog.convertImageNode(textNode, "image").converted)
        assertFalse(FlowModuleCatalog.convertImageNode(condNode, "image").converted)
        assertEquals("click", clickNode.getString("type"))
        val sameTypeNode = FlowModuleCatalog.create(FlowModuleCatalog.byKey.getValue("image"))
        assertFalse(FlowModuleCatalog.convertImageNode(sameTypeNode, "image").converted)
    }
}
