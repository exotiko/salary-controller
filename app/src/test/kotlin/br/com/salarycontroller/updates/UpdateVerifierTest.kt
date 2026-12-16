package br.com.salarycontroller.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UpdateVerifierTest {
    private val bytes = "fake apk bytes".toByteArray()
    private val sha = UpdateVerifier.sha256Hex(bytes)

    private fun manifest(
        versionCode: Long = 2,
        sha256: String = sha,
        sizeBytes: Long? = bytes.size.toLong()
    ) = UpdateManifest(versionCode, "1.1.0", "app.apk", sha256, sizeBytes)

    @Test
    fun computesKnownSha256AndVerifiesFile() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            UpdateVerifier.sha256Hex("abc".toByteArray())
        )
        val file = Files.createTempFile("update", ".apk").toFile()
        try {
            file.writeBytes(bytes)
            UpdateVerifier.verifyChecksum(file, manifest())
            assertThrows(IllegalArgumentException::class.java) {
                UpdateVerifier.verifyChecksum(file, manifest(sha256 = "b".repeat(64)))
            }
            assertThrows(IllegalArgumentException::class.java) {
                UpdateVerifier.verifyChecksum(file, manifest(sizeBytes = bytes.size + 1L))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun verifiesPackageIdentityAndNewerVersion() {
        UpdateVerifier.verifyIdentity(
            ArchiveIdentity("br.com.salarycontroller", 2L), manifest(), 1L
        )
        assertThrows(IllegalArgumentException::class.java) {
            UpdateVerifier.verifyIdentity(ArchiveIdentity("com.other.app", 2L), manifest(), 1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateVerifier.verifyIdentity(ArchiveIdentity("br.com.salarycontroller", 2L), manifest(), 2L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateVerifier.verifyIdentity(ArchiveIdentity("br.com.salarycontroller", 3L), manifest(), 1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateVerifier.verifyIdentity(null, manifest(), 1L)
        }
    }

    @Test
    fun verifiesWholeApkWithInjectedInspector() {
        val file = Files.createTempFile("update", ".apk").toFile()
        try {
            file.writeBytes(bytes)
            UpdateVerifier.verifyApk(file, manifest(), 1L) {
                ArchiveIdentity("br.com.salarycontroller", 2L)
            }
            assertThrows(IllegalArgumentException::class.java) {
                UpdateVerifier.verifyApk(file, manifest(), 1L) {
                    ArchiveIdentity("br.com.salarycontroller", 1L)
                }
            }
            val missing = File(file.parentFile, "missing-update.apk")
            assertThrows(IllegalArgumentException::class.java) {
                UpdateVerifier.verifyApk(missing, manifest(), 1L) { null }
            }
        } finally {
            file.delete()
        }
    }
}
