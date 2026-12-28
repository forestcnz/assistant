package com.forest.android.assistant.core.sync

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

internal class WebDavException(message: String) : IOException(message)

/** 轻量的 WebDAV 客户端：支持 PROPFIND、MKCOL、PUT、GET、MOVE、DELETE。 */
internal class WebDavClient(private val config: WebDavConfig) {
    data class Entry(
        val relativePath: String,
        val isDirectory: Boolean,
        val lastModified: Long,
        val size: Long
    )

    private val baseUrl: HttpUrl = SyncSettings.normalizeServerUrl(config.serverUrl).toHttpUrlOrNull()
        ?: throw WebDavException("WebDAV 地址格式无效")
    private val baseSegments: List<String> = baseUrl.pathSegments.dropLastWhile { it.isEmpty() }
    private val ensuredDirs = hashSetOf<String>()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val normalizedBaseUrl: String get() = baseUrl.toString()

    /** 测试连接：确认地址可达、认证通过且远程目录存在。 */
    fun testConnection() {
        val entries = propfind("", true, 0)
            ?: throw WebDavException("远程目录不存在，请先在 WebDAV 中创建该目录")
        if (entries.isEmpty()) throw WebDavException("服务器未返回有效的 WebDAV 响应")
    }

    /** 列出目录的直接子项（不包含目录自身），路径相对于 WebDAV 根目录。 */
    fun listDirectory(relativeDir: String): List<Entry> {
        val entries = propfind(relativeDir, true, 1) ?: return emptyList()
        val self = relativeDir.trim('/')
        val prefix = if (self.isEmpty()) "" else "$self/"
        return entries.filter { entry ->
            entry.relativePath != self && (self.isEmpty() || entry.relativePath.startsWith(prefix))
        }
    }

    /** 递归列出目录下的全部子项（包含文件和子目录），带访问深度与数量上限避免异常服务器导致死循环。 */
    fun listTree(relativeDir: String): List<Entry> {
        val result = mutableListOf<Entry>()
        val visited = hashSetOf<String>()
        fun walk(dir: String, depth: Int) {
            if (depth > 32 || result.size >= MAX_TREE_ENTRIES || !visited.add(dir)) return
            listDirectory(dir).forEach { entry ->
                if (result.size >= MAX_TREE_ENTRIES) return
                result += entry
                if (entry.isDirectory) walk(entry.relativePath, depth + 1)
            }
        }
        walk(relativeDir.trim('/'), 0)
        return result
    }

    /** 确保目录存在；不存在时逐级 MKCOL，已存在（405）视为成功。 */
    fun ensureDirectory(relativeDir: String) {
        if (relativeDir in ensuredDirs) return
        if (relativeDir.isBlank()) {
            val code = mkcol(urlFor("", true))
            if (code !in 200..299 && code != 405) {
                if (code == 409) throw WebDavException("远程目录不存在，请先在 WebDAV 中创建该目录")
                throw codeError(code)
            }
            ensuredDirs += ""
            return
        }
        ensureDirectory("")
        var current = ""
        relativeDir.trim('/').split('/').filter { it.isNotEmpty() }.forEach { part ->
            current = if (current.isEmpty()) part else "$current/$part"
            if (current in ensuredDirs) return@forEach
            val code = mkcol(urlFor(current, true))
            if (code !in 200..299 && code != 405) {
                throw WebDavException("无法创建远程目录：$current（HTTP $code）")
            }
            ensuredDirs += current
        }
    }

    fun upload(relativeFile: String, file: File) {
        val request = requestBuilder(urlFor(relativeFile, false))
            .put(file.asRequestBody(OCTET_STREAM))
            .build()
        call(request) { response ->
            if (response.code !in 200..299) {
                if (response.code == 404 || response.code == 409) {
                    throw WebDavException("远程目录不存在，无法上传：${file.name}")
                }
                throw codeError(response.code)
            }
        }
    }

    fun download(relativeFile: String, target: File) {
        val request = requestBuilder(urlFor(relativeFile, false)).get().build()
        call(request) { response ->
            if (response.code != 200) throw codeError(response.code)
            val body = response.body ?: throw WebDavException("WebDAV 未返回文件内容")
            target.outputStream().buffered().use { output ->
                body.byteStream().use { input -> input.copyTo(output) }
            }
        }
    }

    /** 删除文件或目录；404 视为已不存在。 */
    fun delete(relativePath: String, directory: Boolean) {
        val request = requestBuilder(urlFor(relativePath, directory)).delete().build()
        call(request) { response ->
            if (response.code in 200..299 || response.code == 404) return@call
            throw codeError(response.code)
        }
    }

    /**
     * 移动/重命名远端文件或目录。
     * 返回 false 表示服务器不支持 MOVE（405/501），调用方可以退回直接上传。
     */
    fun move(
        sourceRelative: String,
        sourceIsDirectory: Boolean,
        destRelative: String,
        destIsDirectory: Boolean
    ): Boolean {
        val sourceUrl = urlFor(sourceRelative, sourceIsDirectory)
        val destUrl = urlFor(destRelative, destIsDirectory)
        val request = requestBuilder(sourceUrl)
            .method("MOVE", ByteArray(0).toRequestBody(null))
            .header("Destination", destUrl.toString())
            .header("Overwrite", "T")
            .build()
        return call(request) { response ->
            when {
                response.code in 200..299 -> true
                response.code == 405 || response.code == 501 -> false
                else -> throw codeError(response.code)
            }
        }
    }

    private fun propfind(relativeDir: String, directory: Boolean, depth: Int): List<Entry>? {
        val request = requestBuilder(urlFor(relativeDir, directory))
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA))
            .header("Depth", depth.toString())
            .header("Accept", "application/xml, text/xml, */*")
            .build()
        return call(request) { response ->
            when {
                response.code == 404 -> null
                response.code in 200..299 -> parseMultiStatus(response.body?.string().orEmpty())
                else -> throw codeError(response.code)
            }
        }
    }

    private fun mkcol(url: HttpUrl): Int {
        val request = requestBuilder(url).method("MKCOL", ByteArray(0).toRequestBody(null)).build()
        return call(request) { it.code }
    }

    private fun parseMultiStatus(xml: String): List<Entry> {
        if (xml.isBlank()) throw WebDavException("WebDAV 返回内容为空")
        val document = try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            factory.setExpandEntityReferences(false)
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (error: Exception) {
            throw WebDavException("WebDAV 返回内容无法解析")
        }
        val responses = mutableListOf<Element>()
        document.documentElement?.let { collectElements(it, "response", responses) }
        return responses.mapNotNull { response ->
            val href = firstElement(response, "href")?.textContent?.trim().orEmpty()
            if (href.isEmpty()) return@mapNotNull null
            val resolved = runCatching { baseUrl.resolve(href) }.getOrNull()
                ?: baseUrl.resolve(href.replace(" ", "%20"))
                ?: return@mapNotNull null
            val segments = resolved.pathSegments.dropLastWhile { it.isEmpty() }
            if (segments.size < baseSegments.size || segments.take(baseSegments.size) != baseSegments) {
                return@mapNotNull null
            }
            val relative = segments.drop(baseSegments.size).joinToString("/")
            val isDirectory = firstElement(response, "collection") != null || href.endsWith("/")
            val lastModified = firstElement(response, "getlastmodified")?.textContent?.let(::parseHttpDate) ?: 0L
            val size = firstElement(response, "getcontentlength")?.textContent?.trim()?.toLongOrNull() ?: 0L
            Entry(relative, isDirectory, lastModified, size.coerceAtLeast(0L))
        }
    }

    private fun collectElements(node: Node, localName: String, out: MutableList<Element>) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                if (elementName(child) == localName) out += child else collectElements(child, localName, out)
            }
        }
    }

    private fun firstElement(root: Element, localName: String): Element? {
        val queue = ArrayDeque<Element>()
        queue += root
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val children = current.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child is Element) {
                    if (elementName(child) == localName) return child
                    queue += child
                }
            }
        }
        return null
    }

    private fun elementName(element: Element): String =
        element.localName ?: element.nodeName.substringAfter(':')

    private fun parseHttpDate(raw: String): Long {
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy"
        )
        patterns.forEach { pattern ->
            val result = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                    isLenient = false
                }.parse(raw.trim())?.time
            }.getOrNull()
            if (result != null) return result
        }
        return 0L
    }

    private fun requestBuilder(url: HttpUrl): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "DiaoDiaoAssistant-Android")
        if (config.username.isNotEmpty() || config.pass.isNotEmpty()) {
            builder.header("Authorization", Credentials.basic(config.username, config.pass, Charsets.UTF_8))
        }
        return builder
    }

    private fun urlFor(relative: String, directory: Boolean): HttpUrl {
        val basePath = baseUrl.encodedPath.trimEnd('/')
        val segments = relative.trim('/').split('/').filter { it.isNotEmpty() }
        val encodedRelative = segments.joinToString("/") { encodeSegment(it) }
        val path = buildString {
            append(basePath)
            if (encodedRelative.isNotEmpty()) append('/').append(encodedRelative)
            if (directory) append('/')
        }.ifEmpty { "/" }
        return baseUrl.newBuilder().encodedPath(path).query(null).fragment(null).build()
    }

    private fun encodeSegment(segment: String): String {
        val bytes = segment.toByteArray(Charsets.UTF_8)
        val out = StringBuilder()
        val unreserved = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        bytes.forEach { byte ->
            val code = byte.toInt() and 0xFF
            if (code < 0x80 && unreserved.indexOf(code.toChar()) >= 0) {
                out.append(code.toChar())
            } else {
                out.append('%').append(String.format(Locale.US, "%02X", code))
            }
        }
        return out.toString()
    }

    private fun <T> call(request: Request, block: (Response) -> T): T {
        val response = try {
            http.newCall(request).execute()
        } catch (error: IOException) {
            throw WebDavException("无法连接 WebDAV 服务器：${error.message ?: "网络错误"}")
        }
        return try {
            response.use(block)
        } catch (error: WebDavException) {
            throw error
        } catch (error: IOException) {
            throw WebDavException("WebDAV 请求失败：${error.message ?: "网络错误"}")
        }
    }

    private fun codeError(code: Int): WebDavException = WebDavException(when (code) {
        401 -> "WebDAV 认证失败，请检查用户名和密码"
        403 -> "WebDAV 无访问权限，请检查账号或目录权限"
        404 -> "远程路径不存在（HTTP 404）"
        405 -> "WebDAV 服务器不支持该操作（HTTP 405）"
        409 -> "远程目录不存在或路径冲突（HTTP 409）"
        507 -> "WebDAV 存储空间不足（HTTP 507）"
        else -> "WebDAV 请求失败（HTTP $code）"
    })

    private companion object {
        const val MAX_TREE_ENTRIES = 5_000
        val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
        val OCTET_STREAM = "application/octet-stream".toMediaType()
        const val PROPFIND_BODY =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>"""
    }
}
