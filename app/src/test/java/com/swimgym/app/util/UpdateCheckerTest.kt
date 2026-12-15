package com.swimgym.app.util

import com.swimgym.app.util.UpdateChecker.ApkAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun `the apk named after the tag wins over other matching assets`() {
        val assets = listOf(
            ApkAsset("swimgym-abi-arm64.apk", "https://github.com/a", "aa"),
            ApkAsset("swimgym-v1.0p70.apk", "https://github.com/b", "bb"),
            ApkAsset("notes.txt", "https://github.com/c", null)
        )

        val asset = UpdateChecker.selectApkAsset(assets, "v1.0p70")

        assertEquals(ApkAsset("swimgym-v1.0p70.apk", "https://github.com/b", "bb"), asset)
    }

    @Test
    fun `falls back to the first matching apk when the tag-named one is absent`() {
        val assets = listOf(
            ApkAsset("notes.txt", "https://github.com/c", null),
            ApkAsset("swimgym-abi-arm64.apk", "https://github.com/a", "aa")
        )

        assertEquals("https://github.com/a", UpdateChecker.selectApkAsset(assets, "v1.0p70")?.downloadUrl)
    }

    @Test
    fun `minor bump with a smaller patch number is detected as newer`() {
        assertTrue(UpdateChecker.isNewerVersion("1.0p50", "v1.1p1"))
        assertTrue(UpdateChecker.isNewerVersion("v1.0p45", "v2.0p1"))
    }

    @Test
    fun `patch and minor components are compared independently`() {
        assertTrue(UpdateChecker.isNewerVersion("1.9p99", "1.10p1"))
        assertTrue(UpdateChecker.isNewerVersion("1.0p9", "1.0p10"))
        assertFalse(UpdateChecker.isNewerVersion("1.0p45", "1.0p45"))
        assertFalse(UpdateChecker.isNewerVersion("1.1p1", "1.0p99"))
    }
}
