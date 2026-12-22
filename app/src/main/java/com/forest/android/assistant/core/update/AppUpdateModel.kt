package com.forest.android.assistant.core.update

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.forest.android.assistant.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal enum class DownloadPhase { IDLE, STARTING, DOWNLOADING, INTERRUPTED, VERIFYING, READY }

internal data class AppUpdateState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val official: Boolean? = null,
    val automatic: Boolean = true,
    val checking: Boolean = false,
    val availableUpdate: UpdateManifest? = null,
    val notice: String? = null,
    val downloadPhase: DownloadPhase = DownloadPhase.IDLE,
    val receivedBytes: Long = 0,
    val downloadSizeBytes: Long = 0,
    val downloadSource: String? = null,
    // 最近一次成功获取更新清单的数据源，尚未开始下载时用于展示来源。
    val manifestSource: String? = null,
    // 启动检查发现的新版本；界面顶部提示展示后清空。
    val startupUpdatePrompt: UpdateManifest? = null,
)

internal class AppUpdateModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    private val repository = UpdateRepository(application)
    private val downloads = UpdateDownloads(application, prefs)
    private val downloadMutex = Mutex()
    private val mutableState = MutableStateFlow(AppUpdateState(automatic = prefs.getBoolean("automatic", true)))
    val state = mutableState.asStateFlow()
    private var installedCode = 0L
    private var currentDownload: UpdateDownload? = null
    private var downloadRefresh: Job? = null
    private var startupChecked = false

    init {
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) { downloads.installedPackage() }
            installedCode = installed.longVersionCodeCompat
            val official = downloads.isOfficial(installed)
            val saved = withContext(Dispatchers.IO) {
                downloads.restore()?.takeIf {
                    val manifest = it.manifest
                    if (official && manifest.versionCode > installedCode && manifest.minSdk <= Build.VERSION.SDK_INT) true
                    else {
                        downloads.clear(it)
                        false
                    }
                }
            }
            currentDownload = saved
            val savedSource = if (saved == null) null else withContext(Dispatchers.IO) { downloads.downloadSource() }
            mutableState.update {
                it.copy(
                    currentVersion = installed.versionName ?: BuildConfig.VERSION_NAME,
                    official = official,
                    availableUpdate = saved?.manifest,
                    downloadPhase = if (saved == null) DownloadPhase.IDLE else DownloadPhase.DOWNLOADING,
                    downloadSizeBytes = saved?.sizeBytes ?: 0,
                    downloadSource = savedSource,
                )
            }
        }
    }

    fun setAutomatic(enabled: Boolean) {
        prefs.edit().putBoolean("automatic", enabled).apply()
        mutableState.update { it.copy(automatic = enabled) }
        if (enabled) check(manual = false)
    }

    fun check(manual: Boolean) {
        checkInternal(manual = manual, force = false, startup = false)
    }

    /** APP 启动时检查一次更新，不受每日检查间隔限制；发现新版本时触发顶部提示。 */
    fun checkOnStartup() {
        if (startupChecked) return
        startupChecked = true
        checkInternal(manual = false, force = true, startup = true)
    }

    fun dismissStartupPrompt() {
        mutableState.update { it.copy(startupUpdatePrompt = null) }
    }

    private fun checkInternal(manual: Boolean, force: Boolean, startup: Boolean) {
        val current = state.value
        if (current.official != true || current.checking || current.downloadPhase != DownloadPhase.IDLE) return
        if (!manual && !current.automatic) return
        val now = System.currentTimeMillis()
        if (!force && !manual && now - prefs.getLong("last_check", 0) in 0 until CHECK_INTERVAL_MS) return
        prefs.edit().putLong("last_check", now).apply()
        mutableState.update { it.copy(checking = true, notice = null) }
        viewModelScope.launch {
            val checked = try {
                repository.check()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 仅启动检查遇到网络异常时保持静默，其余检查仍按原逻辑提示错误。
                if (startup) {
                    mutableState.update { it.copy(checking = false, notice = null) }
                    return@launch
                }
                val message = when (error) {
                    is SocketTimeoutException -> "连接超时"
                    is UnknownHostException -> "无法访问服务器"
                    is IOException -> error.message?.take(100) ?: "网络请求失败"
                    else -> "更新清单无效"
                }
                mutableState.update { it.copy(checking = false, availableUpdate = null, manifestSource = null,
                    notice = "检查更新失败：$message") }
                return@launch
            }
            val manifest = checked.manifest
            val notice = when {
                manifest.versionCode <= installedCode -> "已是最新版本"
                manifest.minSdk > Build.VERSION.SDK_INT -> "新版需要 Android API ${manifest.minSdk} 或更高版本"
                else -> null
            }
            val latest = manifest.takeIf { notice == null }
            mutableState.update {
                it.copy(
                    checking = false,
                    availableUpdate = latest,
                    manifestSource = checked.source,
                    notice = notice,
                    startupUpdatePrompt = if (startup && latest != null) latest else it.startupUpdatePrompt,
                )
            }
        }
    }

    fun showNotice(message: String) {
        mutableState.update { it.copy(notice = message) }
    }

    /** 切换数据源后清空旧来源提示，并在空闲时立即按新数据源检查一次更新。 */
    fun refreshForDataSourceChange() {
        if (state.value.downloadPhase != DownloadPhase.IDLE) return
        mutableState.update { it.copy(manifestSource = null, notice = null) }
        check(manual = true)
    }

    fun startDownload() {
        viewModelScope.launch {
            downloadMutex.withLock {
                val current = state.value
                if (current.checking || current.downloadPhase != DownloadPhase.IDLE) return@withLock
                val manifest = current.availableUpdate ?: return@withLock
                showDownload(DownloadPhase.STARTING, source = null)
                try {
                    val download = withContext(Dispatchers.IO) {
                        downloads.start(manifest)
                    }
                    currentDownload = download
                    enqueue(download)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    showDownload(DownloadPhase.IDLE, error.message ?: "无法开始下载，请重试")
                }
            }
        }
    }

    fun retryDownload() {
        viewModelScope.launch {
            downloadMutex.withLock {
                val saved = currentDownload ?: return@withLock
                val current = state.value
                if (current.downloadPhase != DownloadPhase.INTERRUPTED) return@withLock
                try {
                    val download = if (saved.legacyId == null) saved else withContext(Dispatchers.IO) {
                        if (downloads.status(saved).status == DownloadStatus.COMPLETE) saved else downloads.replaceLegacy(saved)
                    }
                    currentDownload = download
                    if (download.legacyId != null) showDownload(DownloadPhase.DOWNLOADING) else enqueue(download)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    showDownload(DownloadPhase.INTERRUPTED, error.message ?: "无法重试下载", current.receivedBytes)
                }
            }
        }
    }

    private suspend fun enqueue(download: UpdateDownload) {
        val received = state.value.receivedBytes
        showDownload(DownloadPhase.STARTING, receivedBytes = received)
        try {
            downloads.enqueue(download)
            showDownload(DownloadPhase.DOWNLOADING, receivedBytes = received)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            showDownload(DownloadPhase.INTERRUPTED, "无法启动下载，请重试", received)
        }
    }

    fun cancelDownload() {
        viewModelScope.launch {
            downloadMutex.withLock {
                val download = currentDownload ?: return@withLock
                withContext(Dispatchers.IO) { downloads.clear(download) }
                currentDownload = null
                val notice = if (state.value.downloadPhase == DownloadPhase.READY) "已删除安装包" else "已取消下载"
                showDownload(DownloadPhase.IDLE, notice, source = null)
            }
        }
    }

    fun refreshDownload() {
        if (downloadRefresh?.isActive == true) return
        downloadRefresh = viewModelScope.launch { readDownloadProgress() }
    }

    private suspend fun readDownloadProgress() {
        downloadMutex.withLock {
            val download = currentDownload ?: return
            val phase = state.value.downloadPhase
            if (phase != DownloadPhase.DOWNLOADING && (phase != DownloadPhase.INTERRUPTED || download.legacyId == null)) return
            val (progress, source) = try {
                withContext(Dispatchers.IO) { downloads.status(download) to downloads.downloadSource() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showDownload(DownloadPhase.INTERRUPTED, "无法读取下载状态，请重试", state.value.receivedBytes)
                return
            }
            when (progress.status) {
                DownloadStatus.COMPLETE -> {
                    try {
                        showDownload(DownloadPhase.VERIFYING, source = source)
                        withContext(Dispatchers.IO) { downloads.verifiedApk(download) }
                        showDownload(DownloadPhase.READY, source = source)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        failDownload(download, error.message ?: "安装包校验失败")
                    }
                }
                DownloadStatus.INTERRUPTED -> {
                    val message = when {
                        progress.assetMissing -> "安装包暂不可用"
                        else -> progress.message ?: "下载中断，可立即重试"
                    }
                    showDownload(DownloadPhase.INTERRUPTED, message, progress.received, source = source)
                }
                DownloadStatus.ACTIVE -> showDownload(DownloadPhase.DOWNLOADING, receivedBytes = progress.received, source = source)
            }
        }
    }

    suspend fun prepareInstaller(): Intent? = downloadMutex.withLock {
        val download = currentDownload ?: return null
        if (state.value.downloadPhase != DownloadPhase.READY) return null
        showDownload(DownloadPhase.VERIFYING)
        val app = getApplication<Application>()
        try {
            val file = withContext(Dispatchers.IO) { downloads.verifiedApk(download) }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            showDownload(DownloadPhase.READY)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (error: CancellationException) {
            showDownload(DownloadPhase.READY)
            throw error
        } catch (error: Exception) {
            failDownload(download, error.message ?: "安装包校验失败")
            null
        }
    }

    private suspend fun failDownload(download: UpdateDownload, reason: String) {
        withContext(Dispatchers.IO) { downloads.clear(download) }
        currentDownload = null
        showDownload(DownloadPhase.IDLE, reason, source = null)
    }

    private fun showDownload(
        phase: DownloadPhase,
        notice: String? = null,
        receivedBytes: Long = 0,
        source: String? = mutableState.value.downloadSource,
    ) {
        mutableState.update {
            it.copy(downloadPhase = phase, receivedBytes = receivedBytes, notice = notice,
                downloadSizeBytes = currentDownload?.sizeBytes ?: 0, downloadSource = source)
        }
    }

    private companion object {
        const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    }
}
