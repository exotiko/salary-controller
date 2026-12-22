package br.com.salarycontroller.discovery

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KnownServerCacheTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        clearPreferences()
    }

    @After
    fun tearDown() {
        clearPreferences()
    }

    private fun clearPreferences() {
        context.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("app_sync", Context.MODE_PRIVATE).edit().clear().apply()
    }

    @Test
    fun savesValidatedLocalUrlAndServerIdAndSupportsClear() {
        val cache = KnownServerCache(context)
        assertNull(cache.get())

        cache.save("192.168.0.10:8080/", "server-1")
        val remembered = cache.get()
        assertNotNull(remembered)
        assertEquals("http://192.168.0.10:8080", remembered!!.baseUrl)
        assertEquals("server-1", remembered.serverId)
        assertEquals("http://192.168.0.10:8080", KnownServerCache(context).getUrl())

        cache.save("http://192.168.0.11:8080", null)
        assertEquals("http://192.168.0.11:8080", cache.getUrl())
        assertNull(cache.getServerId())

        cache.clear()
        assertNull(cache.get())
        assertNull(cache.getUrl())
        assertNull(cache.getServerId())
    }

    @Test
    fun rejectsNonLocalAddressesAndIgnoresInvalidStoredValues() {
        val cache = KnownServerCache(context)
        assertThrows(IllegalArgumentException::class.java) {
            cache.save("http://8.8.8.8:8080", "server-1")
        }
        assertNull(cache.get())

        context.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("base_url", "http://8.8.8.8:8080")
            .putString("server_id", "server-1")
            .putBoolean("legacy_migrated", true)
            .apply()
        assertNull(cache.get())
        assertNull(cache.getUrl())
    }

    @Test
    fun seedsFromLegacySyncCachedUrlOnceAndDoesNotReseedAfterClear() {
        context.getSharedPreferences("app_sync", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_server_url", "http://192.168.15.3:8080")
            .putString("paired_server_id", "server-legacy")
            .apply()

        val cache = KnownServerCache(context)
        val remembered = cache.get()
        assertNotNull(remembered)
        assertEquals("http://192.168.15.3:8080", remembered!!.baseUrl)
        assertEquals("server-legacy", remembered.serverId)

        cache.clear()
        assertNull(KnownServerCache(context).get())

        cache.save("http://192.168.15.4:8080", "server-new")
        assertEquals("http://192.168.15.4:8080", cache.getUrl())
        assertEquals("server-new", cache.getServerId())
    }

    @Test
    fun legacyInvalidUrlIsIgnoredDuringMigration() {
        context.getSharedPreferences("app_sync", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_server_url", "http://example.com:8080")
            .putString("paired_server_id", "server-legacy")
            .apply()
        val cache = KnownServerCache(context)
        assertNull(cache.get())
        cache.save("http://192.168.0.20:8080", "server-2")
        assertEquals("http://192.168.0.20:8080", cache.getUrl())
        assertEquals("server-2", cache.getServerId())
    }
}
