package com.forest.android.assistant.core.flow

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 可编辑的流程文档：包住 flow.json 的 JSONObject，所有结构操作只改动目标节点。
 * 未知模块和未知字段原样保留，保存时不会因为原生编辑器不认识而丢失。
 */
class FlowDocument private constructor(private val root: JSONObject) {

    /** 节点在树中的位置；顶层节点的 parentId 为 null，slot 统一为 children。 */
    data class Location(
        val parentId: String?,
        val slot: String,
        val index: Int,
        val node: JSONObject
    )

    /** 大纲展开后的节点信息，number 是同一列表内的序号（从 1 开始）。 */
    data class FlatNode(
        val node: JSONObject,
        val parentId: String?,
        val slot: String,
        val index: Int,
        val depth: Int,
        val number: Int,
        val insideRepeat: Boolean
    )

    /** “移动到容器”可选目标；index 为插入位置，0 表示容器开头。 */
    data class ContainerTarget(
        val parentId: String?,
        val slot: String,
        val index: Int,
        val label: String
    )

    val json: JSONObject get() = root
    val nodes: JSONArray get() = root.getJSONArray("nodes")

    fun serialize(): String = root.toString(2) + "\n"

    fun find(id: String): Location? = locate(nodes, null, "children", id)

    /** 读取指定容器；父节点不存在时返回空数组。 */
    fun list(parentId: String?, slot: String = "children"): JSONArray {
        if (parentId == null) return nodes
        val node = find(parentId)?.node ?: return JSONArray()
        return node.optJSONArray(slot) ?: JSONArray()
    }

    /** 在指定位置插入节点；索引越界时自动夹到合法范围。 */
    fun insert(parentId: String?, slot: String, index: Int, node: JSONObject): Location {
        val target = mutableList(parentId, slot)
        val at = index.coerceIn(0, target.length())
        insertAt(target, at, node)
        if (parentId != null) {
            // 新建分支数组后需要写回父节点，否则只是改了临时数组。
            val parent = find(parentId)?.node ?: error("父步骤不存在")
            parent.put(slot, target)
        }
        return Location(parentId, slot, at, node)
    }

    /** 批量插入片段节点，并为每个节点及子树生成新 ID；返回插入后的位置列表。 */
    fun insertAll(parentId: String?, slot: String, index: Int, nodes: JSONArray): List<Location> {
        val target = mutableList(parentId, slot)
        val at = index.coerceIn(0, target.length())
        val inserted = mutableListOf<Location>()
        for (position in 0 until nodes.length()) {
            val copy = JSONObject(nodes.getJSONObject(position).toString())
            regenerateIds(copy)
            insertAt(target, at + position, copy)
            inserted += Location(parentId, slot, at + position, copy)
        }
        if (parentId != null) {
            val parent = find(parentId)?.node ?: error("父步骤不存在")
            parent.put(slot, target)
        }
        return inserted
    }

    fun remove(id: String): Location? {
        val location = find(id) ?: return null
        val list = list(location.parentId, location.slot)
        list.remove(location.index)
        return location
    }

    /** 在同一层内上移或下移；delta 为 -1 / 1。 */
    fun move(id: String, delta: Int): Boolean {
        val location = find(id) ?: return false
        val list = list(location.parentId, location.slot)
        val target = location.index + delta
        if (target !in 0 until list.length()) return false
        val current = list.getJSONObject(location.index)
        val other = list.getJSONObject(target)
        list.put(location.index, other)
        list.put(target, current)
        return true
    }

    /** 拖拽移动到目标容器前校验类型限制和目标槽位，并禁止移入自身子树。 */
    fun canMoveTo(id: String, parentId: String?, slot: String): Boolean {
        val source = find(id) ?: return false
        if (parentId == id || isDescendant(parentId, id)) return false
        val parentNode = if (parentId == null) null else find(parentId)?.node ?: return false
        val sourceType = source.node.optString("type")
        val parentType = parentNode?.optString("type")
        if (sourceType == "switchCase") return parentType == "imageSwitch" && slot == "children"
        if (parentType == "imageSwitch" && slot == "children") return false
        val topLevel = parentId == null
        return when (sourceType) {
            "anchor", "onError" -> topLevel && slot == "children"
            "break", "continue" -> ancestorTypes(parentId).contains("repeat")
            else -> true
        }
    }

    /**
     * 移动到另一个容器末尾。禁止把节点移进自己的子树，避免形成环。
     * targetIndex 等于目标数组长度时表示追加到末尾。
     */
    fun moveTo(id: String, parentId: String?, slot: String, targetIndex: Int): Boolean {
        val source = find(id) ?: return false
        if (!canMoveTo(id, parentId, slot)) return false
        val sourceList = list(source.parentId, source.slot)
        val targetList = list(parentId, slot)
        // 同层移动时，先移除会让目标索引前移一位。
        var adjusted = targetIndex.coerceAtLeast(0)
        if (source.parentId == parentId && source.slot == slot && adjusted > source.index) adjusted--
        val node = sourceList.getJSONObject(source.index)
        sourceList.remove(source.index)
        val at = adjusted.coerceIn(0, targetList.length())
        insertAt(targetList, at, node)
        // list() 对顶层返回真实数组；对容器返回真实引用。仅缺省分支需要写回。
        if (parentId != null && (find(parentId)?.node?.optJSONArray(slot) == null)) {
            find(parentId)?.node?.put(slot, targetList)
        }
        return true
    }

    /** 复制节点（含子树）并生成新 ID；副本插在原节点之后。 */
    fun duplicate(id: String): Location? {
        val source = find(id) ?: return null
        val copy = JSONObject(source.node.toString())
        regenerateIds(copy)
        val list = list(source.parentId, source.slot)
        val at = (source.index + 1).coerceIn(0, list.length())
        insertAt(list, at, copy)
        return Location(source.parentId, source.slot, at, copy)
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean {
        val node = find(id)?.node ?: return false
        node.put("enabled", enabled)
        return true
    }

    fun setTitle(id: String, title: String): Boolean {
        val node = find(id)?.node ?: return false
        node.put("title", title)
        return true
    }

    /** 将找图类节点就地转换为另一种找图组件，保留通用参数、节点 ID 与位置。 */
    fun convertImageNode(id: String, targetType: String): FlowModuleCatalog.ImageConversionResult {
        val node = find(id)?.node ?: return FlowModuleCatalog.ImageConversionResult(false, "", targetType)
        return FlowModuleCatalog.convertImageNode(node, targetType)
    }

    /** 按执行顺序展开整棵树，供大纲列表渲染。 */
    fun flatten(): List<FlatNode> {
        val result = mutableListOf<FlatNode>()
        fun walk(list: JSONArray, parentId: String?, slot: String, depth: Int, insideRepeat: Boolean) {
            for (index in 0 until list.length()) {
                val node = list.optJSONObject(index) ?: continue
                val type = node.optString("type")
                result += FlatNode(node, parentId, slot, index, depth, index + 1, insideRepeat)
                val nestedRepeat = insideRepeat || type == "repeat"
                for (key in SLOTS) {
                    node.optJSONArray(key)?.let { walk(it, node.optString("id"), key, depth + 1, nestedRepeat) }
                }
            }
        }
        walk(nodes, null, "children", 0, false)
        return result
    }

    /** 可作为“移动到”目标的容器开头和末尾；excludeId 子树会被排除。 */
    fun containerTargets(excludeId: String? = null): List<ContainerTarget> {
        val result = mutableListOf<ContainerTarget>()
        // 同时提供开头和末尾，移动后可以再回到大纲调整顺序；空容器两个位置相同，只保留开头。
        fun addTarget(parentId: String?, slot: String, length: Int, startLabel: String, endLabel: String) {
            result += ContainerTarget(parentId, slot, 0, startLabel)
            if (length > 0) result += ContainerTarget(parentId, slot, length, endLabel)
        }
        addTarget(null, "children", nodes.length(), "主流程开头", "主流程末尾")
        fun walk(list: JSONArray, insideExcluded: Boolean) {
            for (index in 0 until list.length()) {
                val node = list.optJSONObject(index) ?: continue
                val id = node.optString("id")
                val excluded = insideExcluded || id == excludeId
                val moduleName = FlowModuleCatalog.displayName(node)
                val customTitle = node.optString("title").trim()
                // 有自定义标题时带上标题，否则只显示模块名，避免出现「顺序组」或「命中分支」重复。
                val suffix = if (
                    customTitle.isBlank() ||
                    customTitle == moduleName ||
                    customTitle == node.optString("type") ||
                    (node.optString("type") == "switchCase" && customTitle == "命中分支")
                ) {
                    ""
                } else {
                    "「$customTitle」"
                }
                if (!excluded) {
                    when (node.optString("type")) {
                        "sequence" -> addTarget(
                            id, "children", node.optJSONArray("children")?.length() ?: 0,
                            "顺序组${suffix}开头", "顺序组${suffix}末尾"
                        )
                        "repeat" -> addTarget(
                            id, "children", node.optJSONArray("children")?.length() ?: 0,
                            "循环${suffix}开头", "循环${suffix}末尾"
                        )
                        "condition" -> {
                            addTarget(
                                id, "then", node.optJSONArray("then")?.length() ?: 0,
                                "条件${suffix}如果分支开头", "条件${suffix}如果分支末尾"
                            )
                            addTarget(
                                id, "else", node.optJSONArray("else")?.length() ?: 0,
                                "条件${suffix}否则分支开头", "条件${suffix}否则分支末尾"
                            )
                        }
                        "onError" -> addTarget(
                            id, "children", node.optJSONArray("children")?.length() ?: 0,
                            "异常兜底步骤开头", "异常兜底步骤末尾"
                        )
                        "imageSwitch" -> addTarget(
                            id, "else", node.optJSONArray("else")?.length() ?: 0,
                            "图片分支${suffix}都不命中开头", "图片分支${suffix}都不命中末尾"
                        )
                        "switchCase" -> addTarget(
                            id, "children", node.optJSONArray("children")?.length() ?: 0,
                            "${moduleName}${suffix}开头", "${moduleName}${suffix}末尾"
                        )
                    }
                }
                for (key in SLOTS) {
                    node.optJSONArray(key)?.let { walk(it, excluded) }
                }
            }
        }
        walk(nodes, false)
        return result
    }

    /** 当前插入位置是否允许该模块；与编译器的约束保持一致。 */
    fun canInsert(type: String, parentId: String?, slot: String): Boolean {
        val parentType = parentId?.let { find(it)?.node?.optString("type") }
        if (parentType == "imageSwitch" && slot == "children") return type == "switchCase"
        val topLevel = parentId == null
        return when (type) {
            "anchor", "onError" -> topLevel && slot == "children" &&
                (type != "onError" || flatten().none {
                    it.node.optString("type") == "onError" && it.node.optBoolean("enabled", true)
                })
            "break", "continue" -> ancestorTypes(parentId).contains("repeat")
            "switchCase" -> false
            else -> true
        }
    }

    /** 生成不与现有锚点重复的名称。 */
    fun uniqueAnchorName(): String {
        val names = flatten().filter { it.node.optString("type") == "anchor" }
            .map { FlowModuleCatalog.properties(it.node).optString("name") }
            .toSet()
        var index = 1
        while ("锚点$index" in names) index++
        return "锚点$index"
    }

    /** 当前文档引用到的素材文件名（不含 images/ 前缀）。 */
    fun imageNames(): Set<String> = linkedSetOf<String>().apply {
        fun visit(fields: JSONObject, key: String) {
            fields.optString(key).takeIf { it.isNotBlank() }?.let { add(imageName(it)) }
        }
        fun walk(list: JSONArray?) {
            if (list == null) return
            for (index in 0 until list.length()) {
                val node = list.optJSONObject(index) ?: continue
                val type = node.optString("type")
                val fields = FlowModuleCatalog.properties(node)
                val firstKind = fields.optString("conditionKind", "image")
                val secondKind = fields.optString("secondKind", "text")
                if (type in setOf("image", "imageNearCenter", "imageStreak", "waitImageAppear", "waitImageGone", "waitImageAppearGone", "waitClick", "waitEvent", "switchCase")) {
                    visit(fields, "asset")
                }
                if (type == "multiImage" || type == "dialogClear") {
                    fields.optJSONArray("images")?.let { images ->
                        for (imageIndex in 0 until images.length()) {
                            images.optJSONObject(imageIndex)?.let { visit(it, "asset") }
                        }
                    }
                }
                if (type in setOf("condition", "waitCondition", "repeat")) {
                    if (firstKind == "image") visit(fields, "conditionValue")
                    if (secondKind == "image") visit(fields, "secondValue")
                }
                for (key in SLOTS) walk(node.optJSONArray(key))
            }
        }
        walk(nodes)
    }

    fun stepCount(): Int = flatten().size

    fun containerCount(): Int = flatten().count {
        it.node.optString("type") in setOf("sequence", "repeat", "condition", "onError", "imageSwitch")
    }

    /** 用实际编译器校验当前文档；失败会抛出带中文原因的异常。 */
    fun validate() {
        FlowCompiler.compile(root)
    }

    private fun ancestorTypes(parentId: String?): List<String> {
        val result = mutableListOf<String>()
        var current = parentId
        while (current != null) {
            val location = find(current) ?: break
            result += location.node.optString("type")
            current = location.parentId
        }
        return result
    }

    private fun isDescendant(candidateId: String?, ancestorId: String): Boolean {
        var current = candidateId
        while (current != null) {
            if (current == ancestorId) return true
            current = find(current)?.parentId
        }
        return false
    }

    private fun mutableList(parentId: String?, slot: String): JSONArray {
        if (parentId == null) return nodes
        val node = find(parentId)?.node ?: error("父步骤不存在")
        return node.optJSONArray(slot) ?: JSONArray().also { node.put(slot, it) }
    }

    private fun regenerateIds(node: JSONObject) {
        node.put("id", newId())
        for (key in SLOTS) {
            node.optJSONArray(key)?.let { list ->
                for (index in 0 until list.length()) list.optJSONObject(index)?.let { regenerateIds(it) }
            }
        }
    }

    private fun locate(list: JSONArray, parentId: String?, slot: String, id: String): Location? {
        for (index in 0 until list.length()) {
            val node = list.optJSONObject(index) ?: continue
            if (node.optString("id") == id) return Location(parentId, slot, index, node)
            for (key in SLOTS) {
                node.optJSONArray(key)?.let { children ->
                    locate(children, node.optString("id"), key, id)?.let { return it }
                }
            }
        }
        return null
    }

    private fun imageName(raw: String): String = raw.replace('\\', '/').removePrefix("images/")

    companion object {
        private val SLOTS = listOf("children", "then", "else")

        fun parse(source: String): FlowDocument {
            val root = JSONObject(source)
            require(root.optInt("schemaVersion", 1) == 1) { "流程版本不受支持" }
            if (!root.has("nodes")) root.put("nodes", JSONArray())
            return FlowDocument(root)
        }

        fun empty(): FlowDocument = parse(FlowCompiler.initialDocument())

        /** 与 Web 编辑器一致的短 ID：只使用字母、数字、下划线和短横线。 */
        fun newId(): String = "n_" + UUID.randomUUID().toString().replace("-", "").take(12)

        internal fun insertAt(array: JSONArray, index: Int, value: Any) {
            val copy = (0 until array.length()).map { array.get(it) }
            while (array.length() > 0) array.remove(0)
            val at = index.coerceIn(0, copy.size)
            for (position in copy.indices) {
                if (position == at) array.put(value)
                array.put(copy[position])
            }
            if (at == copy.size) array.put(value)
        }
    }
}
