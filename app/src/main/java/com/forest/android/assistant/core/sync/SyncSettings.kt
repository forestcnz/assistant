package com.forest.android.assistant.core.sync

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** WebDAV 连接配置，仅保存在本机 SharedPreferences 中，不随数据同步。 */
internal data class WebDavConfig(
    val serverUrl: String = "",
    val username: String = "",
    val pass: String = ""
)

internal object SyncSettings {
    private const val PREFS = "webdav_sync"
    private const val KEY_URL = "server_url"
    private const val KEY_USERNAME = "username"
    private const val KEY_PASSWORD = "pass"

    fun load(context: Context): WebDavConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WebDavConfig(
            serverUrl = prefs.getString(KEY_URL, "").orEmpty(),
            username = prefs.getString(KEY_USERNAME, "").orEmpty(),
            pass = prefs.getString(KEY_PASSWORD, "").orEmpty()
        )
    }

    fun save(context: Context, config: WebDavConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL, config.serverUrl)
            .putString(KEY_USERNAME, config.username)
            .putString(KEY_PASSWORD, config.pass)
            .apply()
    }

    /** 规范化 WebDAV 目录地址：仅接受 http/https，去掉查询参数并保留末尾斜杠。 */
    fun normalizeServerUrl(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "请填写 WebDAV 目录地址" }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("WebDAV 地址格式无效，需以 http:// 或 https:// 开头")
        val clean = parsed.newBuilder().query(null).fragment(null).build()
        val normalized = if (clean.encodedPath.endsWith("/")) clean
        else clean.newBuilder().encodedPath(clean.encodedPath + "/").build()
        return normalized.toString()
    }
}

internal const val SYNC_GROUP_FILE = ".task-groups.json"
internal const val SYNC_ORDER_FILE = ".task-order.json"
internal const val SYNC_SCHEDULE_FILE = "schedules.json"
internal val SYNC_DATA_FILES = listOf(SYNC_GROUP_FILE, SYNC_ORDER_FILE, SYNC_SCHEDULE_FILE)
