package com.forest.android.assistant.core.update

import android.app.DownloadManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.forest.android.assistant.BuildConfig
import com.forest.android.assistant.core.market.DownloadSourcePreference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal data class UpdateDownload(
    val fileName: String,
    val manifest: UpdateManifest,
    val legacyId: Long? = null,
) {
    val sizeBytes get() = manifest.sizeBytes
    val url get() = manifest.apkUrl
    // 下载源为 GitHub 地址，CNB 地址由已校验的 GitHub 地址推导。
    val urls get() = listOfNotNull(url, mirrorUpdateUrl(url)).distinct()
    /** 按数据源设置筛选本次允许使用的下载地址；自动模式保留全部并按探测速度排序。 */
    fun urlsFor(preference: DownloadSourcePreference): List<String> = when (preference) {
        DownloadSourcePreference.AUTO -> urls
        DownloadSourcePreference.GITHUB -> urls.filter { it.startsWith(GITHUB_RELEASES) }
        DownloadSourcePreference.CNB -> urls.filter { it.startsWith(CNB_RELEASES) }
    }
    val payloadName get() = fileName
    val partialName get() = "$payloadName.download"
    val workName get() = "app-update-$fileName"
}

internal enum class DownloadStatus { ACTIVE, INTERRUPTED, COMPLETE }

internal data class DownloadProgress(
    val status: DownloadStatus,
    val received: Long = 0,
    val message: String? = null,
    val assetMissing: Boolean = false,
)

internal class UpdateDownloads(
    private val context: Context,
    private val prefs: SharedPreferences,
) {
    private val manager by lazy { context.getSystemService(DownloadManager::class.java) }
    private val workManager by lazy { WorkManager.getInstance(context) }
    private val packageManager = context.packageManager

    // Android 9 起签名信息由 signingInfo 提供；Android 7/8 只能用已废弃的 signatures
    private val signatureFlags: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    /**
     * 解析 APK 文件时使用的标志：Android 9/10 的 getPackageArchiveInfo 只有带
     * GET_SIGNATURES 才会收集证书，只传 GET_SIGNING_CERTIFICATES 会得到空 signingInfo。
     * 同时带上两个标志：高版本优先 signingInfo，Android 9/10 回退 signatures。
     */
    private val archiveSignatureFlags: Int
        get() {
            @Suppress("DEPRECATION")
            val legacy = PackageManager.GET_SIGNATURES
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                legacy or PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                legacy
            }
        }

    fun installedPackage(): PackageInfo = packageManager.getPackageInfo(context.packageName, signatureFlags)

    @Suppress("DEPRECATION")
    fun isOfficial(info: PackageInfo): Boolean {
        // Android 9/10 解析 APK 文件时 signingInfo 可能为空，回退到 signatures 证书列表。
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: info.signatures
        } else {
            info.signatures
        } ?: return false
        return signers.size == 1 && sha256(signers.single().toByteArray()) == BuildConfig.RELEASE_CERTIFICATE_SHA256
    }

    fun restore(): UpdateDownload? {
        val saved = prefs.getString("download", null) ?: return null
        var id: Long? = null
        var name = ""
        return try {
            val json = JSONObject(saved)
            if (json.has("id")) id = json.getLong("id").also { require(it > 0) }
            name = json.getString("fileName")
            require(fileNamePattern.matches(name))
            // 旧记录的第一项对应 DownloadManager 实际下载的地址。
            val manifest = json.optJSONObject("manifest")
                ?: json.getJSONArray("offers").getJSONObject(0).getJSONObject("manifest")
            val update = UpdateManifest.parse(manifest)
            // 旧版本可能保存过增量更新下载记录，这类记录不再支持，直接清理。
            require(!json.has("patchUrl"))
            UpdateDownload(name, update, id)
        } catch (_: Exception) {
            prefs.edit().remove("download").remove(KEY_DOWNLOAD_SOURCE).apply()
            if (fileNamePattern.matches(name)) removeFiles(id, name)
            null
        }
    }

    fun start(manifest: UpdateManifest): UpdateDownload {
        val directory = updateDirectory()
        check(directory.isDirectory || directory.mkdirs()) { "无法创建下载目录" }
        check(directory.usableSpace >= manifest.sizeBytes) { "设备空间不足，请清理后重试" }
        val download = UpdateDownload("${UUID.randomUUID()}.apk", manifest)
        save(download)
        return download
    }

    private fun save(download: UpdateDownload) {
        val json = JSONObject().put("fileName", download.fileName).put("manifest", download.manifest.toJson())
        // 新下载或替换下载记录时清空上一次的下载源展示。
        check(prefs.edit().putString("download", json.toString()).remove(KEY_DOWNLOAD_SOURCE).commit()) { "无法保存下载记录" }
    }

    /** 记录 Worker 当前实际使用的下载源，供界面轮询显示。 */
    fun setDownloadSource(source: String?) {
        if (source == null) prefs.edit().remove(KEY_DOWNLOAD_SOURCE).apply()
        else prefs.edit().putString(KEY_DOWNLOAD_SOURCE, source).apply()
    }

    fun downloadSource(): String? = prefs.getString(KEY_DOWNLOAD_SOURCE, null)

    suspend fun enqueue(download: UpdateDownload) {
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setInputData(workDataOf(UpdateDownloadWorker.FILE_NAME to download.fileName))
            .build()
        workManager.enqueueUniqueWork(download.workName, ExistingWorkPolicy.REPLACE, request).await()
    }

    suspend fun replaceLegacy(download: UpdateDownload): UpdateDownload {
        val replacement = download.copy(fileName = "${UUID.randomUUID()}.apk", legacyId = null)
        save(replacement)
        discard(download)
        return replacement
    }

    suspend fun status(download: UpdateDownload): DownloadProgress {
        val directory = updateDirectory()
        if (download.legacyId == null && File(directory, download.fileName).isFile) {
            return DownloadProgress(DownloadStatus.COMPLETE)
        }
        val id = download.legacyId
        if (id != null) return legacyStatus(id)

        if (File(directory, download.payloadName).isFile) return DownloadProgress(DownloadStatus.COMPLETE)
        val work = workManager.getWorkInfosForUniqueWorkFlow(download.workName).first().firstOrNull()
        val received = File(directory, download.partialName).length()
        if (work != null && !work.state.isFinished) return DownloadProgress(DownloadStatus.ACTIVE, received)
        // Worker 可能在上一次文件检查之后才完成原子重命名。
        if (work?.state == WorkInfo.State.SUCCEEDED && File(directory, download.payloadName).isFile) {
            return DownloadProgress(DownloadStatus.COMPLETE)
        }
        val output = work?.outputData
        return DownloadProgress(DownloadStatus.INTERRUPTED, received,
            output?.getString(UpdateDownloadWorker.ERROR),
            assetMissing = output?.getBoolean(UpdateDownloadWorker.ASSET_MISSING, false) == true,
        )
    }

    private fun legacyStatus(id: Long): DownloadProgress {
        return manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return@use DownloadProgress(DownloadStatus.INTERRUPTED)
            val received = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> DownloadProgress(DownloadStatus.COMPLETE)
                DownloadManager.STATUS_FAILED, DownloadManager.STATUS_PAUSED -> DownloadProgress(
                    DownloadStatus.INTERRUPTED, received,
                    if (reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) "设备空间不足，请清理后重试" else null,
                )
                else -> DownloadProgress(DownloadStatus.ACTIVE, received)
            }
        } ?: DownloadProgress(DownloadStatus.INTERRUPTED)
    }

    suspend fun clear(download: UpdateDownload) {
        prefs.edit().remove("download").remove(KEY_DOWNLOAD_SOURCE).commit()
        discard(download)
    }

    private suspend fun discard(download: UpdateDownload) {
        if (download.legacyId == null) {
            try {
                workManager.cancelUniqueWork(download.workName).await()
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // 下载记录已移除，尚未启动的 Worker 会自行结束。
            } finally {
                updateTransferMutex.withLock { removeFiles(null, download.fileName) }
            }
        } else {
            removeFiles(download.legacyId, download.fileName)
        }
    }

    private fun removeFiles(id: Long?, fileName: String) {
        if (id != null) runCatching { manager.remove(id) }
        runCatching {
            val directory = updateDirectory()
            // 同时清理旧版本可能遗留的增量包文件。
            for (payload in listOf(fileName, "$fileName.hdiff")) {
                File(directory, payload).delete()
                File(directory, "$payload.download").delete()
                File(directory, "$payload.download.etag").delete()
            }
            File(directory, "$fileName.part.apk").delete()
        }
    }

    fun verifiedApk(download: UpdateDownload): File {
        val file = File(updateDirectory(), download.fileName)
        verifyApk(file, download.manifest)
        return file
    }

    private fun verifyApk(file: File, manifest: UpdateManifest) {
        require(file.isFile && file.length() == manifest.sizeBytes) { "安装包大小不符" }
        require(sha256(file) == manifest.sha256) { "安装包 SHA-256 校验失败" }
        val archive = packageManager.getPackageArchiveInfo(file.path, archiveSignatureFlags)
        require(archive != null && archive.packageName == context.packageName && isOfficial(archive)) {
            "安装包的包名或签名不匹配"
        }
        require(archive.longVersionCodeCompat == manifest.versionCode && archive.versionName == manifest.versionName &&
            archive.longVersionCodeCompat > installedPackage().longVersionCodeCompat
        ) { "安装包版本不匹配" }
    }

    internal fun updateDirectory(): File {
        val storage = requireNotNull(context.getExternalFilesDir(null)) { "应用存储不可用" }
        return File(storage, "app-updates")
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().hex()
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val KEY_DOWNLOAD_SOURCE = "download_source"
        val fileNamePattern = Regex("[0-9a-f-]{36}\\.apk")
    }
}

internal val updateTransferMutex = Mutex()
