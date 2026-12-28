package com.forest.android.assistant.core.sync

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File

internal data class SyncServerState(
    val entities: Map<String, SyncBaseline> = emptyMap(),
    val lastSyncAt: Long = 0L
)

/**
 * 本机保存的 WebDAV 同步基线，按规范化后的服务器地址分开记录。
 * 文件只保存在应用私有目录，不参与同步。
 */
internal object SyncStateStore {
    private const val FILE_NAME = "webdav-sync-state.json"
    private const val VERSION = 1

    private fun stateFile(context: Context) = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun load(context: Context, serverUrl: String): SyncServerState {
        val document = readDocument(context)
        val server = document.optJSONObject("servers")?.optJSONObject(serverUrl) ?: return SyncServerState()
        val entitiesJson = server.optJSONObject("entities")
        val entities = linkedMapOf<String, SyncBaseline>()
        if (entitiesJson != null) {
            val keys = entitiesJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = entitiesJson.optJSONObject(key) ?: continue
                val local = item.optString("local", "")
                val remote = item.optString("remote", "")
                if (local.isNotEmpty() && remote.isNotEmpty()) {
                    entities[key] = SyncBaseline(local, remote)
                }
            }
        }
        return SyncServerState(entities, server.optLong("lastSyncAt", 0L))
    }

    @Synchronized
    fun save(context: Context, serverUrl: String, entities: Map<String, SyncBaseline>, syncAt: Long) {
        val document = readDocument(context)
        val servers = document.optJSONObject("servers") ?: JSONObject()
        val server = JSONObject()
        val entitiesJson = JSONObject()
        entities.forEach { (key, baseline) ->
            entitiesJson.put(key, JSONObject().put("local", baseline.localStamp).put("remote", baseline.remoteStamp))
        }
        server.put("entities", entitiesJson)
        server.put("lastSyncAt", syncAt)
        servers.put(serverUrl, server)
        document.put("servers", servers)
        write(context, document)
    }

    /** 清除指定 WebDAV 地址的本机同步基线；清空远端前调用，避免后续同步把远端删除误判为删除本地。 */
    @Synchronized
    fun clearServer(context: Context, serverUrl: String) {
        val document = readDocument(context)
        val servers = document.optJSONObject("servers") ?: return
        if (!servers.has(serverUrl)) return
        servers.remove(serverUrl)
        document.put("servers", servers)
        write(context, document)
    }

    /** 兼容旧文件或损坏文件：读取失败时按空状态处理，不阻塞同步。 */
    private fun readDocument(context: Context): JSONObject {
        return try {
            val file = stateFile(context)
            if (!file.isFile) JSONObject()
            else JSONObject(file.readText()).also {
                require(it.optInt("version", VERSION) == VERSION) { "不支持的同步状态版本" }
                it.put("version", VERSION)
            }
        } catch (_: Exception) {
            JSONObject().put("version", VERSION)
        }
    }

    private fun write(context: Context, document: JSONObject) {
        document.put("version", VERSION)
        val atomic = AtomicFile(stateFile(context))
        val out = atomic.startWrite()
        try {
            out.write((document.toString(2) + "\n").toByteArray(Charsets.UTF_8))
            atomic.finishWrite(out)
        } catch (error: Exception) {
            atomic.failWrite(out)
            throw error
        }
    }
}
