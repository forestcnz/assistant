package com.forest.android.assistant.core.market

import android.content.Context
import com.forest.android.assistant.BuildConfig
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.core.task.TaskZip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** 下载字节和阶段来自实际操作，回调在 IO 线程，界面负责切回主线程；source 为当前实际下载源名称。 */
internal data class MarketImportProgress(
    val phase: String,
    val receivedBytes: Long = 0,
    val totalBytes: Long = 0,
    val source: String? = null,
)

internal class MarketRepository(private val context: Context) {
    suspend fun load(fresh: Boolean = false): List<MarketRelease> = loadWithSources(fresh).releases

    suspend fun loadWithSources(fresh: Boolean = false): MarketCatalogResult = withContext(Dispatchers.IO) {
        // 按设置读取指定数据源；自动模式并发读取全部来源，单个镜像不可用时仍使用其余目录。
        val available = DownloadSourceSettings.marketSources(context)
        val outcomes = coroutineScope {
            available.map { source ->
                async {
                    try {
                        source to Result.success(loadSource(source, fresh))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        source to Result.failure(error)
                    }
                }
            }.awaitAll()
        }
        val catalogs = outcomes.mapNotNull { (source, result) -> result.getOrNull()?.let { source to it } }
        if (catalogs.isEmpty()) {
            throw outcomes.firstNotNullOfOrNull { it.second.exceptionOrNull() } ?: IOException("暂时无法连接脚本市场")
        }
        MarketCatalogResult(MarketCatalog.merge(catalogs), catalogs.map { it.first })
    }

    private fun loadSource(source: MarketDataSource, fresh: Boolean): List<MarketRelease> {
        // 跟踪发布时重新解析最新 Release，避免复用指向旧 Release 的缓存重定向。
        val query = if (fresh) "?refresh=${System.currentTimeMillis()}" else ""
        val bytes = download("${source.catalogUrl}$query", fresh) { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_CATALOG_BYTES) { "市场目录过大" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        return MarketCatalog.parse(bytes.toString(Charsets.UTF_8), source)
    }

    suspend fun installedTasks(taskNames: List<String>): Map<MarketSource, String> = withContext(Dispatchers.IO) {
        buildMap {
            taskNames.forEach { name ->
                val source = TaskZip.marketSource(TaskManager.taskDir(context, name))
                if (source != null && source !in this) put(source, name)
            }
        }
    }

    suspend fun importTask(release: MarketRelease, name: String, overwrite: Boolean,
        onProgress: (MarketImportProgress) -> Unit = {}): String = withContext(Dispatchers.IO) {
        onProgress(MarketImportProgress("检查脚本信息"))
        require(BuildConfig.VERSION_CODE >= release.minAppVersionCode) { "请先更新雕雕助手" }
        val current = load().firstOrNull { it.source == release.source }
            ?: error("脚本已下架，请返回市场刷新")
        require(current.sameReleaseAs(release)) { "脚本信息已更新，请返回市场刷新" }
        val archive = File.createTempFile("market-", ".zip", context.cacheDir)
        val job = currentCoroutineContext()
        try {
            var lastError: Exception? = null
            val sources = current.downloadSources.ifEmpty { listOf(current.dataSource) }.distinct()
            for (source in sources) {
                try {
                    downloadAndVerify(job, source, archive, release, onProgress)
                    lastError = null
                    break
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // 当前镜像下载或校验失败时换下一个数据源重试。
                    lastError = error
                }
            }
            lastError?.let { throw it }
            job.ensureActive()
            onProgress(MarketImportProgress("导入任务", release.sizeBytes, release.sizeBytes))
            TaskZip.importMarketTask(context, archive, release, name, overwrite)
        } finally {
            archive.delete()
        }
    }

    private fun downloadAndVerify(
        job: CoroutineContext,
        source: MarketDataSource,
        archive: File,
        release: MarketRelease,
        onProgress: (MarketImportProgress) -> Unit,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        var lastReported = 0L
        val url = source.zipUrl(release.revision, release.source.scriptId)
        onProgress(MarketImportProgress("正在下载", 0, release.sizeBytes, source.displayName))
        download(url) { input ->
            archive.outputStream().buffered().use { output ->
                val buffer = ByteArray(8192)
                while (true) {
                    job.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    require(size <= release.sizeBytes) { "下载文件超过预期大小" }
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    if (size - lastReported >= 64 * 1024 || size == release.sizeBytes) {
                        lastReported = size
                        onProgress(MarketImportProgress("正在下载", size, release.sizeBytes, source.displayName))
                    }
                }
            }
        }
        onProgress(MarketImportProgress("校验文件", size, release.sizeBytes, source.displayName))
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        require(size == release.sizeBytes && sha == release.sha256) { "文件校验失败，请刷新市场后重试" }
    }

    private fun <T> download(address: String, fresh: Boolean = false, read: (InputStream) -> T): T {
        var uri = URI(address)
        repeat(6) {
            require(uri.scheme == "https" && uri.port in setOf(-1, 443) &&
                uri.userInfo == null && uri.host in DOWNLOAD_HOSTS) { "市场下载地址无效" }
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 8_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", "DiaoDiaoAssistant-Android")
                if (fresh) {
                    connection.useCaches = false
                    connection.setRequestProperty("Cache-Control", "no-cache")
                }
                when (val status = connection.responseCode) {
                    200 -> return connection.inputStream.buffered().use(read)
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: throw IOException("市场下载链接无效")
                        uri = uri.resolve(location)
                    }
                    404, 410 -> throw IOException("市场目录或脚本暂不可下载，请刷新后重试")
                    else -> throw IOException("市场服务器返回 HTTP $status")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("市场下载链接重定向次数过多")
    }

    private companion object {
        const val MAX_CATALOG_BYTES = 1024 * 1024
        val DOWNLOAD_HOSTS = MarketDataSource.entries.flatMap { it.downloadHosts }.toSet()
    }
}
