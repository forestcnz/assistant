package com.forest.android.assistant.core.update

import android.content.Context
import com.forest.android.assistant.core.market.DownloadSourcePreference
import com.forest.android.assistant.core.market.DownloadSourceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

private val githubManifestUrl = "$GITHUB_RELEASES/latest/download/update.json"
private val cnbManifestUrl = "$CNB_RELEASES/latest/download/update.json"
private val manifestUrls = listOf(githubManifestUrl, cnbManifestUrl)

internal data class CheckedUpdate(val manifest: UpdateManifest, val source: String)

internal class UpdateRepository(private val context: Context) {
    suspend fun check(): CheckedUpdate = withContext(Dispatchers.IO) {
        val urls = when (DownloadSourceSettings.selected(context)) {
            DownloadSourcePreference.GITHUB -> listOf(githubManifestUrl)
            DownloadSourcePreference.CNB -> listOf(cnbManifestUrl)
            DownloadSourcePreference.AUTO -> manifestUrls
        }
        // 自动模式并行请求 GitHub 与 CNB 清单，先成功解析的源胜出，避免较慢或不可达的源拖住检查。
        val executor = Executors.newFixedThreadPool(urls.size) { runnable ->
            Thread(runnable, "update-manifest").apply { isDaemon = true }
        }
        try {
            val completion = ExecutorCompletionService<CheckedUpdate>(executor)
            urls.forEach { address ->
                completion.submit {
                    CheckedUpdate(UpdateManifest.parse(readJson(address)), updateSourceName(address))
                }
            }
            var lastError: Exception? = null
            repeat(urls.size) {
                try {
                    return@withContext completion.take().get()
                } catch (error: ExecutionException) {
                    lastError = (error.cause as? Exception) ?: IOException("更新清单无效")
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("更新检查已取消")
                }
            }
            throw lastError ?: IOException("更新清单无效")
        } finally {
            executor.shutdownNow()
        }
    }

    private fun readJson(address: String): JSONObject {
        var uri = URI(address)
        repeat(8) {
            require(uri.scheme == "https")
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                connection.setRequestProperty("Accept", "application/json, application/octet-stream")
                connection.setRequestProperty("User-Agent", "DiaoDiaoAssistant-Android")
                val status = connection.responseCode
                if (status in 300..399) {
                    uri = uri.resolve(connection.getHeaderField("Location") ?: throw IOException("下载链接无效"))
                } else {
                    if (status == 404) throw IOException("尚未发布更新清单")
                    if (status != 200) throw IOException("服务器返回 HTTP $status")
                    return connection.inputStream.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count == -1) break
                            require(output.size() + count <= 128 * 1024) { "更新清单过大" }
                            output.write(buffer, 0, count)
                        }
                        JSONObject(output.toString(Charsets.UTF_8.name()))
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("下载链接重定向次数过多")
    }
}
