package br.com.salarycontroller.updates

import android.content.Intent
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdateInstallerTest {
    @Test
    fun opensSystemInstallerWithProviderUriWhenPermissionIsGranted() {
        val action = UpdateInstaller.resolveInstallAction(true, "br.com.salarycontroller")
        assertTrue(action is UpdateInstallAction.OpenInstaller)
        val intent = (action as UpdateInstallAction.OpenInstaller).intent
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(UpdateProvider.contentUri(), intent.data)
        assertEquals(UpdateProvider.MIME_TYPE, intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNotEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
    }

    @Test
    fun opensUnknownSourcesSettingWhenInstallPermissionIsMissing() {
        val action = UpdateInstaller.resolveInstallAction(false, "br.com.salarycontroller")
        assertTrue(action is UpdateInstallAction.RequestInstallPermission)
        val intent = (action as UpdateInstallAction.RequestInstallPermission).intent
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package:br.com.salarycontroller", intent.data.toString())
    }
}
