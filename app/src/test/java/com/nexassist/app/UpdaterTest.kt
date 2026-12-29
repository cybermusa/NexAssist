package com.nexassist.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdaterTest {
    private val info = """{"versionCode": 9, "versionName": "2", "url": "https://all", "sha256": "a", "arm64": {"url": "https://small", "sha256": "b"}}"""

    @Test fun `64-bit phones get the small file`() {
        val r = Updater.release(JSONObject(info), arrayOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("https://small" to "b", r.url to r.sha256)
    }

    @Test fun `older phones get the file that works everywhere`() {
        val r = Updater.release(JSONObject(info), arrayOf("armeabi-v7a"))
        assertEquals("https://all" to "a", r.url to r.sha256)
    }
}
