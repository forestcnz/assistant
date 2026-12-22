package com.forest.android.assistant.core.update

import com.forest.android.assistant.core.market.DownloadSourcePreference
import com.forest.android.assistant.core.market.MarketDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

class UpdateTransferTest {
    @get:Rule val folder = TemporaryFolder()

    private val download = UpdateDownload("test.apk", UpdateManifest(
        versionCode = 2, versionName = "0.1.2", minSdk = 29, sizeBytes = 8,
        sha256 = "a".repeat(64), apkUrl = "https://github.com/update.apk",
    ))
    private val etag = "\"release\""
    private val partial get() = File(folder.root, download.partialName)
    private val target get() = File(folder.root, download.payloadName)

    @Test
    fun interruptedResponseIsResumedThroughRedirect() {
        val first = response(200, "abcd", "ETag" to etag, "Content-Length" to "8")
        assertThrows(IOException::class.java) { run(first) }
        assertEquals("abcd", partial.readText())
        assertFalse(target.exists())

        val redirect = response(302, "", "Location" to "https://release-assets.githubusercontent.com/update.apk")
        val resumed = response(206, "efgh", "ETag" to etag, "Content-Range" to "bytes 4-7/8")
        run(redirect, resumed)

        for (request in listOf(redirect, resumed)) {
            assertEquals("bytes=4-", request.getRequestProperty("Range"))
            assertEquals(etag, request.getRequestProperty("If-Range"))
        }
        assertEquals("abcdefgh", target.readText())
        assertFalse(partial.exists())
    }

    @Test
    fun fullResponseReplacesExistingBytes() {
        seedPartial()
        val replacement = response(200, "12345678", "ETag" to "\"new\"")
        run(replacement)
        assertEquals("bytes=4-", replacement.getRequestProperty("Range"))
        assertEquals("12345678", target.readText())
    }

    @Test
    fun invalidRangeIsRetriedWithoutAppending() {
        seedPartial()
        val invalid = response(206, "defgh", "ETag" to etag, "Content-Range" to "bytes 3-7/8")
        val replacement = response(200, "12345678")
        run(invalid, replacement)
        assertNull(replacement.getRequestProperty("Range"))
        assertEquals("12345678", target.readText())
    }

    @Test
    fun preferencesFilterUpdateDownloadUrls() {
        val update = mirroredDownload("preference.apk")
        assertEquals(update.urls, update.urlsFor(DownloadSourcePreference.AUTO))
        assertEquals(listOf(update.urls[0]), update.urlsFor(DownloadSourcePreference.GITHUB))
        assertEquals(listOf(update.urls[1]), update.urlsFor(DownloadSourcePreference.CNB))
    }

    @Test
    fun sourcePreferenceParsingAndMarketMapping() {
        assertEquals(DownloadSourcePreference.AUTO, DownloadSourcePreference.fromStored(null))
        assertEquals(DownloadSourcePreference.AUTO, DownloadSourcePreference.fromStored("unknown"))
        assertEquals(DownloadSourcePreference.CNB, DownloadSourcePreference.fromStored("CNB"))
        assertNull(DownloadSourcePreference.AUTO.marketSource)
        assertEquals(MarketDataSource.GITHUB, DownloadSourcePreference.GITHUB.marketSource)
        assertEquals(MarketDataSource.CNB, DownloadSourcePreference.CNB.marketSource)
    }

    @Test
    fun downloadsFromMirrorWhenPrimarySourceIsUnavailable() {
        val update = mirroredDownload("cnb.apk")
        assertEquals(
            listOf(update.manifest.apkUrl, "$CNB_RELEASES/download/v0.1.7/assistant-v0.1.7-release.apk"),
            update.urls,
        )
        val reported = mutableListOf<String>()
        UpdateTransfer(folder.root, update, openConnection = { uri ->
            val url = uri.toURL()
            connection(url) { request ->
                val probe = request.getRequestProperty("Range") == "bytes=0-0"
                when {
                    url.host == "github.com" -> FakeResponse(503)
                    url.host == "cnb.cool" && probe -> FakeResponse(206)
                    url.host == "cnb.cool" -> FakeResponse(302, headers = mapOf("Location" to "https://asset.cnb.cool/update.apk"))
                    url.host == "asset.cnb.cool" && probe -> FakeResponse(206)
                    url.host == "asset.cnb.cool" -> FakeResponse(200, "abcdefgh")
                    else -> FakeResponse(500)
                }
            }
        }, onSource = { reported += it }).run {}
        assertEquals("abcdefgh", file(update).readText())
        assertEquals(listOf(update.urls[1]), reported)
    }

    @Test
    fun fallsBackToPrimarySourceWhenMirrorDownloadFails() {
        val update = mirroredDownload("fallback.apk")
        val reported = mutableListOf<String>()
        UpdateTransfer(folder.root, update, openConnection = { uri ->
            val url = uri.toURL()
            connection(url) { request ->
                val probe = request.getRequestProperty("Range") == "bytes=0-0"
                when {
                    url.host == "github.com" && probe -> FakeResponse(503)
                    url.host == "github.com" -> FakeResponse(200, "12345678")
                    url.host == "cnb.cool" && probe -> FakeResponse(206)
                    url.host == "cnb.cool" -> FakeResponse(302, headers = mapOf("Location" to "https://asset.cnb.cool/update.apk"))
                    url.host == "asset.cnb.cool" -> FakeResponse(500)
                    else -> FakeResponse(500)
                }
            }
        }, onSource = { reported += it }).run {}
        assertEquals("12345678", file(update).readText())
        assertEquals(listOf(update.urls[1], update.urls[0]), reported)
    }

    private fun mirroredDownload(name: String) = UpdateDownload(name, UpdateManifest(
        versionCode = 8, versionName = "0.1.7", minSdk = 29, sizeBytes = 8,
        sha256 = "a".repeat(64),
        apkUrl = "$GITHUB_RELEASES/download/v0.1.7/assistant-v0.1.7-release.apk",
    ))

    private fun file(download: UpdateDownload) = File(folder.root, download.payloadName)

    private data class FakeResponse(val status: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    private fun connection(url: URL, decide: (HttpsURLConnection) -> FakeResponse): HttpsURLConnection {
        var response = FakeResponse(500)
        return object : HttpsURLConnection(url) {
            override fun getResponseCode(): Int {
                response = decide(this)
                return response.status
            }
            override fun getHeaderField(name: String?) = response.headers[name]
            override fun getInputStream() = ByteArrayInputStream(response.body.toByteArray())
            override fun getCipherSuite() = ""
            override fun getLocalCertificates(): Array<Certificate>? = null
            override fun getServerCertificates(): Array<Certificate>? = null
            override fun usingProxy() = false
            override fun connect() = Unit
            override fun disconnect() = Unit
        }
    }

    private fun seedPartial() {
        partial.writeText("abcd")
        File(folder.root, "${download.partialName}.etag").writeText(etag)
    }

    private fun run(vararg responses: HttpsURLConnection) {
        val remaining = responses.iterator()
        UpdateTransfer(folder.root, download, openConnection = { remaining.next() }).run {}
        assertFalse(remaining.hasNext())
    }

    private fun response(status: Int, body: String, vararg headers: Pair<String, String>): HttpsURLConnection {
        val fields = headers.toMap()
        return object : HttpsURLConnection(URL("https://example.com/update.apk")) {
            override fun getResponseCode() = status
            override fun getHeaderField(name: String?) = fields[name]
            override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
            override fun getCipherSuite() = ""
            override fun getLocalCertificates(): Array<Certificate>? = null
            override fun getServerCertificates(): Array<Certificate>? = null
            override fun usingProxy() = false
            override fun connect() = Unit
            override fun disconnect() = Unit
        }
    }
}
