package com.forest.android.assistant.core.image

/** 灰度、统计量和金字塔共用一个有内存上限的 LRU；支持缓存同模板的不同倍率层，不持有 Bitmap 或脚本会话。 */
internal class TemplateCache(private val maxBytes: Long = 16L * 1024 * 1024) {
    private data class Key(val id: Int, val width: Int = 0, val height: Int = 0)
    private data class Entry(val generation: Int, val template: TemplateMatcher.PreparedTemplate)

    private val entries = LinkedHashMap<Key, Entry>(16, 0.75f, true)
    private val generations = HashMap<Int, Int>()
    private var bytes = 0L

    @Synchronized
    fun getOrPut(
        id: Int,
        generation: Int,
        create: () -> TemplateMatcher.PreparedTemplate
    ): TemplateMatcher.PreparedTemplate = getOrPut(id, generation, 0, 0, create)

    @Synchronized
    fun getOrPut(
        id: Int,
        generation: Int,
        width: Int,
        height: Int,
        create: () -> TemplateMatcher.PreparedTemplate
    ): TemplateMatcher.PreparedTemplate {
        val previousGen = generations[id]
        if (previousGen != null && previousGen != generation) {
            remove(id)
        }
        val key = Key(id, width, height)
        entries[key]?.let {
            if (it.generation == generation) return it.template
        }
        entries.remove(key)?.let { bytes -= it.template.reservedBytes }
        val template = create()
        if (template.reservedBytes > maxBytes) return template
        while (bytes + template.reservedBytes > maxBytes && entries.isNotEmpty()) {
            val eldestKey = entries.entries.iterator().next().key
            entries.remove(eldestKey)?.let { bytes -= it.template.reservedBytes }
            if (entries.keys.none { it.id == eldestKey.id }) {
                generations.remove(eldestKey.id)
            }
        }
        entries[key] = Entry(generation, template)
        generations[id] = generation
        bytes += template.reservedBytes
        return template
    }

    @Synchronized
    fun remove(id: Int) {
        generations.remove(id)
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.id == id) {
                bytes -= entry.value.template.reservedBytes
                iterator.remove()
            }
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        generations.clear()
        bytes = 0
    }
}
