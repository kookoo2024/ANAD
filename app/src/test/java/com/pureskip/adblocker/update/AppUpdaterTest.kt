package com.pureskip.adblocker.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(AppUpdater.isNewerVersion("v1.0.2", "1.0.1"))
        assertTrue(AppUpdater.isNewerVersion("1.10.0", "1.2.9"))
        assertTrue(AppUpdater.isNewerVersion("v2.0", "1.9.9"))

        assertFalse(AppUpdater.isNewerVersion("v1.0.1", "1.0.1"))
        assertFalse(AppUpdater.isNewerVersion("v1.0.0", "1.0.1"))
        assertFalse(AppUpdater.isNewerVersion("v1.0.1-rc1", "1.0.1"))
    }

    @Test
    fun buildsMirroredAndDirectDownloadUrls() {
        val raw = "https://github.com/kookoo2024/ANAD/releases/download/v1.0.1/PureSkip-v1.0.1.apk"
        assertEquals(raw, AppUpdater.buildDownloadUrl(raw, ""))
        assertEquals(
            "https://ghfast.top/$raw",
            AppUpdater.buildDownloadUrl(raw, "https://ghfast.top")
        )
        assertEquals(
            "https://ghfast.top/$raw",
            AppUpdater.buildDownloadUrl(raw, "https://ghfast.top/")
        )
    }

    @Test
    fun parsesReleaseJsonWithApkAsset() {
        val sampleJson = """
            {
              "tag_name": "v1.0.2",
              "name": "净视跳广告 v1.0.2",
              "body": "新增客户端在线更新支持",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/kookoo2024/ANAD/releases/tag/v1.0.2",
              "assets": [
                {
                  "name": "PureSkip-v1.0.2.apk",
                  "size": 3145728,
                  "browser_download_url": "https://github.com/kookoo2024/ANAD/releases/download/v1.0.2/PureSkip-v1.0.2.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdater.parseReleaseJson(sampleJson, "1.0.1")
        assertNotNull(release)
        assertEquals("v1.0.2", release?.tagName)
        assertEquals(3145728L, release?.apkSizeBytes)

        // 若本地已是 1.0.2，则返回 null
        assertNull(AppUpdater.parseReleaseJson(sampleJson, "1.0.2"))
    }
}
