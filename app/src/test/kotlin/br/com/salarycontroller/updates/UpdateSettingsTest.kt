package br.com.salarycontroller.updates

import android.content.Context
import br.com.salarycontroller.data.SalaryDbHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class UpdateSettingsTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteSharedPreferences(UpdateSettings.PREFERENCES_NAME)
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
    }

    @After
    fun tearDown() {
        context.deleteSharedPreferences(UpdateSettings.PREFERENCES_NAME)
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
    }

    @Test
    fun defaultsToConfiguredLanAddressAndSavesOverridesWithoutTouchingSalaryDatabase() {
        val settings = UpdateSettings(context)
        assertEquals("http://192.168.15.3:8080", settings.getServerUrl())
        val normalized = settings.saveServerUrl("192.168.0.10:8080")
        assertEquals("http://192.168.0.10:8080", normalized)
        assertEquals(normalized, UpdateSettings(context).getServerUrl())
        assertFalse(context.getDatabasePath(SalaryDbHelper.DATABASE_NAME).exists())
        settings.clearServerUrl()
        assertEquals("http://192.168.15.3:8080", UpdateSettings(context).getServerUrl())
    }

    @Test
    fun invalidAddressIsRejectedWithoutOverwritingSavedAddress() {
        val settings = UpdateSettings(context)
        settings.saveServerUrl("http://192.168.0.10:8080")
        assertThrows(IllegalArgumentException::class.java) {
            settings.saveServerUrl("http://8.8.8.8:8080")
        }
        assertEquals("http://192.168.0.10:8080", settings.getServerUrl())
    }
}
