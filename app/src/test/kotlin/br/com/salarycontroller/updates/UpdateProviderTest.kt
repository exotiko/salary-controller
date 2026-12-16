package br.com.salarycontroller.updates

import android.content.Context
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class UpdateProviderTest {
    private lateinit var context: Context
    private lateinit var provider: UpdateProvider
    private val payload = "verified apk".toByteArray()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val file = UpdateProvider.updateFile(context)
        file.parentFile?.mkdirs()
        file.writeBytes(payload)
        provider = UpdateProvider()
        val info = ProviderInfo()
        info.authority = UpdateProvider.AUTHORITY
        provider.attachInfo(context, info)
    }

    @After
    fun tearDown() {
        UpdateProvider.updateFile(context).delete()
        File(context.cacheDir, "updates").delete()
    }

    @Test
    fun servesOnlyTheFixedCachedUpdateUriReadOnly() {
        val uri = UpdateProvider.contentUri()
        assertEquals("content://${UpdateProvider.AUTHORITY}/${UpdateProvider.FILE_NAME}", uri.toString())
        assertEquals(UpdateProvider.MIME_TYPE, provider.getType(uri))
        ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(uri, "r")).use { input ->
            assertArrayEquals(payload, input.readAllBytes())
        }

        val other = Uri.parse("content://${UpdateProvider.AUTHORITY}/other.apk")
        assertNull(provider.getType(other))
        assertThrows(FileNotFoundException::class.java) { provider.openFile(other, "r") }
        assertThrows(FileNotFoundException::class.java) { provider.openFile(uri, "w") }
        assertThrows(UnsupportedOperationException::class.java) {
            provider.insert(uri, null)
        }
        assertThrows(UnsupportedOperationException::class.java) {
            provider.delete(uri, null, null)
        }
        assertThrows(UnsupportedOperationException::class.java) {
            provider.update(uri, null, null, null)
        }
    }

    @Test
    fun rejectsMissingCachedApk() {
        UpdateProvider.updateFile(context).delete()
        assertThrows(FileNotFoundException::class.java) {
            provider.openFile(UpdateProvider.contentUri(), "r")
        }
    }
}
