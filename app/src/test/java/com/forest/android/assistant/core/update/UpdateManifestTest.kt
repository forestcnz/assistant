package com.forest.android.assistant.core.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateManifestTest {
    @Test
    fun parserAcceptsOnlyVersionedReleaseApkFromTheExpectedRepository() {
        val update = manifest()
        assertEquals(update, UpdateManifest.parse(JSONObject(update.toJson().toString())))
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifest.parse(update.toJson().put("apkUrl", update.apkUrl.replace("release.apk", "debug.apk")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifest.parse(update.toJson().put("apkUrl", update.apkUrl.replace("github.com", "gitee.com")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifest.parse(update.toJson().put("versionCode", 8.5))
        }
    }

    @Test
    fun cnbMirrorOnlyRewritesVersionedReleaseUrlsFromThisRepository() {
        val github = "$GITHUB_RELEASES/download/v0.1.7/assistant-v0.1.7-release.apk"
        assertEquals("$CNB_RELEASES/download/v0.1.7/assistant-v0.1.7-release.apk", mirrorUpdateUrl(github))
        assertNull(mirrorUpdateUrl("https://example.com/assistant-v0.1.7-release.apk"))
    }

    @Test
    fun sourceNamesMatchDownloadHosts() {
        assertEquals("GitHub", updateSourceName("$GITHUB_RELEASES/download/v0.1.7/assistant-v0.1.7-release.apk"))
        assertEquals("CNB", updateSourceName("$CNB_RELEASES/download/v0.1.7/assistant-v0.1.7-release.apk"))
        assertEquals("CNB", updateSourceName("https://asset.cnb.cool/update.apk"))
        assertEquals("example.com", updateSourceName("https://example.com/update.apk"))
    }

    @Test
    fun parserIgnoresNotesInPreviouslyPublishedManifests() {
        val update = manifest()
        assertEquals(update, UpdateManifest.parse(update.toJson().put("notes", "- fix: internal release work")))
    }

    @Test
    fun parserIgnoresPreviouslyPublishedPatchFields() {
        val update = manifest()
        val json = update.toJson().put("patches", JSONArray().put(JSONObject().put("format", "hdiff-sd-zstd-v1")))
        assertEquals(update, UpdateManifest.parse(json))
    }

    private fun manifest() = UpdateManifest(
        versionCode = 8, versionName = "0.1.7", minSdk = 29, sizeBytes = 1024,
        sha256 = "a".repeat(64), apkUrl = "$GITHUB_RELEASES/download/v0.1.7/assistant-v0.1.7-release.apk",
    )
}
