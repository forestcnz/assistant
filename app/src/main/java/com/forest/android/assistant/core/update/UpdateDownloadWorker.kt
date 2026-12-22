package com.forest.android.assistant.core.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.core.market.DownloadSourceSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.util.concurrent.CancellationException as FutureCancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal class UpdateDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        updateTransferMutex.withLock {
            val prefs = applicationContext.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
            val downloads = UpdateDownloads(applicationContext, prefs)
            val download = downloads.restore()
            if (download == null || download.legacyId != null || download.fileName != inputData.getString(FILE_NAME)) {
                return@withLock Result.failure()
            }
            try {
                val directory = downloads.updateDirectory()
                val preference = DownloadSourceSettings.selected(applicationContext)
                val transfer = UpdateTransfer(directory, download,
                    sourceUrls = download.urlsFor(preference),
                    onSource = { source ->
                        downloads.setDownloadSource(updateSourceName(source))
                    })
                val notification = showNotification(download)
                try {
                    transfer.run { ensureActive() }
                } finally {
                    notification?.cancel(NOTIFICATION_ID)
                }
                Result.success()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                when (error) {
                    is UpdateStorageException -> Result.failure(workDataOf(ERROR to "设备空间不足，请清理后重试"))
                    is UpdateAssetMissingException -> Result.failure(workDataOf(ASSET_MISSING to true))
                    else -> Result.failure()
                }
            }
        }
    }

    private fun showNotification(download: UpdateDownload): NotificationManager? = runCatching {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        // Android 8.0+ 才有通知渠道，低版本走 NotificationCompat 的兼容路径
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "应用更新", NotificationManager.IMPORTANCE_LOW))
        }
        val openApp = PendingIntent.getActivity(applicationContext, NOTIFICATION_ID,
            Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("雕雕助手 ${download.manifest.tag}")
            .setContentText("正在下载更新")
            .setContentIntent(openApp)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        manager
    }.getOrNull()

    companion object {
        const val FILE_NAME = "fileName"
        const val ERROR = "error"
        const val ASSET_MISSING = "assetMissing"
        private const val CHANNEL_ID = "app_update"
        private const val NOTIFICATION_ID = 1006
    }
}

internal class UpdateTransfer(
    directory: File,
    private val download: UpdateDownload,
    private val openConnection: (URI) -> HttpsURLConnection = { it.toURL().openConnection() as HttpsURLConnection },
    private val onSource: (String) -> Unit = {},
    // 数据源设置筛选后的下载地址，未指定时沿用全部地址。
    private val sourceUrls: List<String> = download.urls,
) {
    private val target = File(directory, download.payloadName)
    private val partial = File(directory, download.partialName)
    private val validator = File(directory, "${download.partialName}.etag")

    fun run(checkActive: () -> Unit) {
        if (target.isFile) return

        // 多个下载源时并行探测，优先使用最先响应的源；失败时依次回退到其他源。
        val sources = preferFastestSource(sourceUrls, checkActive)
        var lastError: Exception? = null
        for (source in sources) {
            // 在实际开始下载前上报当前源，供界面显示并随源切换更新。
            onSource(source)
            val size = download.sizeBytes
            val existing = partial.length()
            val etag = if (existing in 1 until size && validator.isFile) validator.readText().takeIf(::strongEtag) else null
            val offset = if (etag != null) existing else 0
            try {
                if (request(source, offset, etag, checkActive)) return
                // 服务端不接受已有续传范围时，从头向同一源重试一次。
                if (request(source, 0, null, checkActive)) return
            } catch (error: UpdateStorageException) {
                throw error
            } catch (error: IOException) {
                // 当前源不可用或中途失败，保留已下载数据并尝试下一个源。
                lastError = error
            }
        }
        throw lastError ?: IOException("没有可用的下载源")
    }

    /** 并行探测各下载源，返回的首项为最快可用源；探测全部失败时保留原始顺序。 */
    private fun preferFastestSource(sources: List<String>, checkActive: () -> Unit): List<String> {
        if (sources.size <= 1) return sources
        val executor = Executors.newFixedThreadPool(sources.size) { runnable ->
            Thread(runnable, "update-source-probe").apply { isDaemon = true }
        }
        try {
            val completion = ExecutorCompletionService<String>(executor)
            val futures = sources.map { source ->
                completion.submit {
                    if (probe(source, checkActive)) source else throw IOException("下载源不可用")
                }
            }
            repeat(sources.size) {
                val completed = try {
                    completion.take()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return sources
                }
                try {
                    val winner = completed.get()
                    futures.forEach { it.cancel(true) }
                    return listOf(winner) + sources.filter { it != winner }
                } catch (_: ExecutionException) {
                    // 该源探测失败，继续等待其他源。
                } catch (_: FutureCancellationException) {
                    return sources
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return sources
                }
            }
        } finally {
            executor.shutdownNow()
        }
        return sources
    }

    /** 用 Range 0-0 轻量探测下载源是否可用，并跟随重定向。 */
    private fun probe(source: String, checkActive: () -> Unit): Boolean {
        var uri = URI(source)
        repeat(8) {
            checkActive()
            if (uri.scheme != "https") return false
            val connection = openConnection(uri)
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 4_000
                connection.readTimeout = 4_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", "DiaoDiaoAssistant-Android")
                connection.setRequestProperty("Range", "bytes=0-0")
                val status = connection.responseCode
                when (status) {
                    in 300..399 -> {
                        uri = uri.resolve(connection.getHeaderField("Location") ?: return false)
                    }
                    200, 206 -> {
                        connection.inputStream.close()
                        return true
                    }
                    else -> return false
                }
            } catch (_: IOException) {
                return false
            } finally {
                connection.disconnect()
            }
        }
        return false
    }

    private fun request(source: String, offset: Long, etag: String?, checkActive: () -> Unit): Boolean {
        var uri = URI(source)
        repeat(8) {
            checkActive()
            if (uri.scheme != "https") throw IOException("下载地址必须使用 HTTPS")
            val connection = openConnection(uri)
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", "DiaoDiaoAssistant-Android")
                if (etag != null) {
                    connection.setRequestProperty("Range", "bytes=$offset-")
                    connection.setRequestProperty("If-Range", etag)
                }
                val status = connection.responseCode
                when (status) {
                    in 300..399 -> {
                        uri = uri.resolve(connection.getHeaderField("Location") ?: throw IOException("下载链接无效"))
                    }
                    200 -> {
                        receive(connection, 0, checkActive)
                        return true
                    }
                    206 -> {
                        if (etag == null) throw IOException("续传响应无效")
                        val range = "bytes $offset-${download.sizeBytes - 1}/${download.sizeBytes}"
                        if (connection.getHeaderField("Content-Range") != range || connection.getHeaderField("ETag") != etag) {
                            return false
                        }
                        receive(connection, offset, checkActive)
                        return true
                    }
                    404, 410 -> throw UpdateAssetMissingException()
                    412, 416 -> if (etag != null) return false else throw IOException("服务器返回 HTTP $status")
                    else -> throw IOException("服务器返回 HTTP $status")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("下载链接重定向次数过多")
    }

    private fun receive(
        connection: HttpsURLConnection,
        start: Long,
        checkActive: () -> Unit,
    ) {
        val size = download.sizeBytes
        val remaining = size - start
        if (connection.contentLengthLong != -1L && connection.contentLengthLong != remaining) {
            throw IOException("更新文件大小不符")
        }
        val reclaimed = if (start == 0L) partial.length() else 0L
        if (remaining > partial.parentFile!!.usableSpace + reclaimed) throw UpdateStorageException()

        connection.inputStream.use { input ->
            RandomAccessFile(partial, "rw").use { output ->
                checkActive()
                if (start == 0L) {
                    output.setLength(0)
                    validator.writeText(connection.getHeaderField("ETag").orEmpty())
                }
                output.seek(start)
                var received = start
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count > size - received) throw IOException("更新文件大小不符")
                    output.write(buffer, 0, count)
                    received += count
                }
                if (received != size) throw IOException("下载中断")
                output.fd.sync()
            }
        }
        checkActive()
        // 同目录 rename 是原子替换（Android 7 没有 java.nio.file）
        if (!partial.renameTo(target)) throw IOException("更新文件改名失败")
        validator.delete()
    }

    private fun strongEtag(value: String): Boolean = value.length >= 2 && value.first() == '"' && value.last() == '"'
}

private class UpdateStorageException : IOException()
private class UpdateAssetMissingException : IOException()
