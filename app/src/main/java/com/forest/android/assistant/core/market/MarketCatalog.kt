package com.forest.android.assistant.core.market

import org.json.JSONObject
import java.net.URI
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal const val MARKET_REPO = "https://github.com/forestcnz/assistant-scripts"
internal const val MARKET_RELEASES = "$MARKET_REPO/releases"
internal const val MARKET_CNB_REPO = "https://cnb.cool/forestcnz/assistant-scripts"
internal const val MAX_MARKET_ZIP_BYTES = 20L * 1024 * 1024

/** 脚本市场数据源：发布目录与安装包统一从各镜像读取，源码仍指向 GitHub 主仓库。 */
internal enum class MarketDataSource(
    val repo: String,
    val releases: String,
    val downloadHosts: Set<String>,
    val displayName: String,
) {
    GITHUB(
        MARKET_REPO,
        MARKET_RELEASES,
        setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"),
        "GitHub",
    ),
    CNB(
        MARKET_CNB_REPO,
        "$MARKET_CNB_REPO/-/releases",
        setOf("cnb.cool", "asset.cnb.cool"),
        "CNB",
    );

    val catalogUrl: String get() = "$releases/latest/download/catalog.json"

    fun zipUrl(revision: String, scriptId: String): String =
        "$releases/download/market-$revision/$scriptId.zip"
}

/** 一次市场加载合并后的目录与成功响应的数据源。 */
internal data class MarketCatalogResult(
    val releases: List<MarketRelease>,
    val sources: List<MarketDataSource>,
)

internal data class MarketSource(val scriptId: String) {
    fun toJson(): JSONObject = JSONObject().put("scriptId", scriptId)

    companion object {
        private val idPattern = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")

        fun parse(json: JSONObject): MarketSource {
            val id = json.getString("scriptId")
            require(id.length <= 48 && idPattern.matches(id)) { "脚本 ID 无效" }
            return MarketSource(id)
        }
    }
}

internal data class MarketRelease(
    val source: MarketSource,
    val title: String,
    val description: String,
    val author: String,
    val targetApp: String?,
    val targetPackage: String?,
    val usage: String,
    val environment: String,
    val capabilities: List<String>,
    val changes: String,
    // ISO 日期（yyyy-MM-dd）：字符串比较与日期先后一致，避免低版本依赖 java.time
    val updatedAt: String,
    val version: Int,
    val minAppVersionCode: Int,
    val sizeBytes: Long,
    val sha256: String,
    val revision: String,
    // 目录元数据来源与可用下载端点（含镜像）；下载失败时按顺序切换。
    val dataSource: MarketDataSource = MarketDataSource.GITHUB,
    val downloadSources: List<MarketDataSource> = listOf(dataSource),
) {
    val primarySource: MarketDataSource
        get() = downloadSources.firstOrNull() ?: dataSource

    val downloadUrls: List<String>
        get() = downloadSources.ifEmpty { listOf(dataSource) }.distinct()
            .map { it.zipUrl(revision, source.scriptId) }
    val downloadUrl: String get() = downloadUrls.first()
    val sourceUrl: String get() =
        "$MARKET_REPO/tree/$revision" + URI(null, null, "/scripts/${targetApp ?: "通用"}/$title", null).toASCIIString()

    /** 导入前核对远端条目内容，忽略镜像来源与下载端点差异。 */
    fun sameReleaseAs(other: MarketRelease): Boolean =
        copy(dataSource = other.dataSource, downloadSources = other.downloadSources) == other
}

internal object MarketCatalog {
    private const val MAX_RELEASES = 500
    private val sha256Pattern = Regex("[0-9a-f]{64}")
    private val revisionPattern = Regex("[0-9a-f]{40}")
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun parse(text: String, dataSource: MarketDataSource = MarketDataSource.GITHUB): List<MarketRelease> {
        val catalog = JSONObject(text)
        require(catalog.getInt("schemaVersion") == 1) { "市场目录版本不受支持" }
        val entries = catalog.getJSONArray("releases")
        require(entries.length() <= MAX_RELEASES) { "市场目录条目过多" }
        val releases = (0 until entries.length()).map { readRelease(entries.getJSONObject(it), dataSource) }
        require(releases.map { it.source }.toSet().size == releases.size) { "市场目录包含重复脚本" }
        return releases.sortedWith(compareByDescending<MarketRelease> { it.updatedAt }.thenBy { it.title })
    }

    /** 合并多个镜像目录：按脚本 ID 去重，元数据优先较新版本且同版本以 GitHub 为准；下载优先 CNB 镜像。 */
    fun merge(catalogs: List<Pair<MarketDataSource, List<MarketRelease>>>): List<MarketRelease> {
        val grouped = linkedMapOf<String, MutableList<MarketRelease>>()
        catalogs.forEach { (_, releases) ->
            releases.forEach { release ->
                grouped.getOrPut(release.source.scriptId) { mutableListOf() } += release
            }
        }
        return grouped.values.map { candidates ->
            val ordered = candidates.sortedWith(
                compareByDescending<MarketRelease> { it.updatedAt }
                    .thenByDescending { it.version }
                    .thenBy { sourcePreference(it.dataSource) }
            )
            val primary = ordered.first()
            val mirrors = ordered.drop(1)
                .filter {
                    it.revision == primary.revision && it.sha256 == primary.sha256 &&
                        it.sizeBytes == primary.sizeBytes
                }
                .map { it.dataSource }
                .distinct()
            val downloads = (listOf(primary.dataSource) + mirrors).distinct()
                .sortedBy(::downloadPreference)
            primary.copy(downloadSources = downloads)
        }.sortedWith(compareByDescending<MarketRelease> { it.updatedAt }.thenBy { it.title })
    }

    private fun sourcePreference(source: MarketDataSource): Int = when (source) {
        MarketDataSource.GITHUB -> 0
        MarketDataSource.CNB -> 1
    }

    private fun downloadPreference(source: MarketDataSource): Int = when (source) {
        MarketDataSource.CNB -> 0
        MarketDataSource.GITHUB -> 1
    }

    private fun readRelease(json: JSONObject, dataSource: MarketDataSource): MarketRelease {
        val size = json.getLong("sizeBytes")
        val sha = json.getString("sha256")
        val revision = json.getString("revision")
        // 旧目录未提供脚本版本，视为首版。
        val version = if (json.has("version")) json.get("version") else 1
        val minVersion = json.getInt("minAppVersionCode")
        val targetApp = json.optionalText("targetApp", 80)?.also(::validateDirectoryName)
        val targetPackage = json.optionalText("targetPackage", 160)
        val title = json.requiredText("title", 50).also(::validateDirectoryName)
        require(size in 1..MAX_MARKET_ZIP_BYTES && sha256Pattern.matches(sha) && revisionPattern.matches(revision)) {
            "市场包校验信息无效"
        }
        require(minVersion > 0) { "最低助手版本无效" }
        require(version is Int && version > 0) { "脚本版本号无效" }
        require(targetPackage == null || (targetApp != null && packagePattern.matches(targetPackage))) {
            "目标应用信息无效"
        }
        val capabilities = json.getJSONArray("capabilities")
        require(capabilities.length() <= 8) { "脚本能力条目过多" }
        return MarketRelease(
            source = MarketSource.parse(json),
            title = title,
            description = json.requiredText("description", 200),
            author = json.requiredText("author", 60),
            targetApp = targetApp,
            targetPackage = targetPackage,
            usage = json.requiredText("usage", 2000),
            environment = json.requiredText("environment", 500),
            capabilities = (0 until capabilities.length()).map {
                capabilities.getString(it).trim().also { value ->
                    require(value.isNotEmpty() && value.length <= 80) { "脚本能力说明无效" }
                }
            },
            changes = json.requiredText("changes", 500),
            updatedAt = parseDate(json.getString("updatedAt")),
            version = version,
            minAppVersionCode = minVersion,
            sizeBytes = size,
            sha256 = sha,
            revision = revision,
            dataSource = dataSource,
            downloadSources = listOf(dataSource)
        )
    }

    /** 严格校验 yyyy-MM-dd（SimpleDateFormat 默认宽松，需要回写比对排除 2026-1-1 之类格式）。 */
    private fun parseDate(text: String): String {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val date = try {
            format.parse(text)
        } catch (_: ParseException) {
            null
        }
        require(date != null && format.format(date) == text) { "市场目录日期无效" }
        return text
    }

    private fun validateDirectoryName(name: String) {
        require(name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.isISOControl() }) {
            "市场源码路径无效"
        }
    }

    private fun JSONObject.requiredText(field: String, limit: Int): String =
        getString(field).trim().also { require(it.isNotEmpty() && it.length <= limit) { "市场目录字段无效：$field" } }

    private fun JSONObject.optionalText(field: String, limit: Int): String? =
        if (isNull(field)) null else requiredText(field, limit)
}
