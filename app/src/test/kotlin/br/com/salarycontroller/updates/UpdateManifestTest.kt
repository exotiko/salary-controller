package br.com.salarycontroller.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {
    private val sha = "a".repeat(64)

    @Test
    fun parsesValidManifestAndComparesVersions() {
        val manifest = UpdateManifest.parse(
            """{"versionCode":2,"versionName":"1.1.0","apkFile":"salary-controller.apk","sha256":"${sha.uppercase()}","sizeBytes":12345,"notes":"  Melhorias  "}"""
        )
        assertEquals(2L, manifest.versionCode)
        assertEquals("1.1.0", manifest.versionName)
        assertEquals("salary-controller.apk", manifest.apkFile)
        assertEquals(sha, manifest.sha256)
        assertEquals(12345L, manifest.sizeBytes)
        assertEquals("Melhorias", manifest.notes)
        assertTrue(manifest.isNewerThan(1L))
        assertFalse(manifest.isNewerThan(2L))
        assertFalse(manifest.isNewerThan(3L))

        val minimal = UpdateManifest.parse(
            """{"versionCode":3,"versionName":"2.0.0","apkFile":"app.apk","sha256":"$sha"}"""
        )
        assertNull(minimal.sizeBytes)
        assertNull(minimal.notes)
    }

    @Test
    fun rejectsMalformedMetadataAndUnsafeApkNames() {
        val invalid = listOf(
            "not json",
            """{"versionName":"1.0","apkFile":"app.apk","sha256":"$sha"}""",
            """{"versionCode":"2","versionName":"1.0","apkFile":"app.apk","sha256":"$sha"}""",
            """{"versionCode":0,"versionName":"1.0","apkFile":"app.apk","sha256":"$sha"}""",
            """{"versionCode":2,"versionName":"","apkFile":"app.apk","sha256":"$sha"}""",
            """{"versionCode":2,"versionName":"1.0","apkFile":"../evil.apk","sha256":"$sha"}""",
            """{"versionCode":2,"versionName":"1.0","apkFile":"sub/app.apk","sha256":"$sha"}""",
            """{"versionCode":2,"versionName":"1.0","apkFile":"app.txt","sha256":"$sha"}""",
            """{"versionCode":2,"versionName":"1.0","apkFile":"app.apk","sha256":"abc"}""",
            """{"versionCode":2,"versionName":"1.0","apkFile":"app.apk","sha256":"${"g".repeat(64)}"}""",
            """{"versionCode":2,"versionName":"1.0","apkFile":"app.apk","sha256":"$sha","sizeBytes":-1}""",
            """{"versionCode":2,"versionName":"1.0","apkFile":"app.apk","sha256":"$sha","notes":5}"""
        )
        for (json in invalid) {
            assertThrows(json, IllegalArgumentException::class.java) {
                UpdateManifest.parse(json)
            }
        }
    }
}
