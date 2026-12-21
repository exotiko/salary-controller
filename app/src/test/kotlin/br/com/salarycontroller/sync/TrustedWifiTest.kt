package br.com.salarycontroller.sync

import android.content.Context
import android.content.SharedPreferences
import br.com.salarycontroller.data.SalaryDbHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TrustedWifiTest {
    private lateinit var context: Context
    private lateinit var settings: SyncSettings

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("app_updates", Context.MODE_PRIVATE).edit().clear().apply()
        settings = SyncSettings(context)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("app_updates", Context.MODE_PRIVATE).edit().clear().apply()
    }

    @Test
    fun pinnedServerAndCachedUrlPersistWhileOldManualUrlIsIgnored() {
        context.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("server_url", "http://192.168.0.20:8080")
            .apply()
        assertNull(settings.getPinnedServerId())
        assertNull(settings.getCachedServerUrl())

        settings.savePinnedServer("server-a", "http://192.168.0.20:8080")
        assertEquals("server-a", SyncSettings(context).getPinnedServerId())
        assertEquals("http://192.168.0.20:8080", SyncSettings(context).getCachedServerUrl())
        settings.saveCachedServerUrl(null)
        assertNull(settings.getCachedServerUrl())
        assertEquals("server-a", settings.getPinnedServerId())

        settings.clearPairing()
        assertNull(settings.getPinnedServerId())
        assertNull(settings.getCachedServerUrl())
    }

    @Test
    fun pairingPersistsTokenAndCanBeCleared() {
        assertFalse(settings.isPaired())
        settings.savePairing("token", "device", "Celular A", "server-a")
        settings.saveCachedServerUrl("http://192.168.0.20:8080")
        assertTrue(SyncSettings(context).isPaired())
        assertEquals("token", settings.getToken())
        assertEquals("device", settings.getDeviceId())
        assertEquals("server-a", settings.getPinnedServerId())
        assertEquals("http://192.168.0.20:8080", settings.getCachedServerUrl())
        settings.clearPairing()
        assertFalse(settings.isPaired())
        assertNull(settings.getPinnedServerId())
        assertNull(settings.getCachedServerUrl())
    }

    @Test
    fun trustedWifiAllowsMultipleBssidsForSameSsidAndRejectsOtherAccessPoints() {
        val first = settings.addTrustedWifi("\"Casa\"", "AA:BB:CC:DD:EE:01")
        assertEquals("Casa", first.ssid)
        assertEquals(setOf("aa:bb:cc:dd:ee:01"), first.bssids)
        val second = settings.addTrustedWifi("Casa", "AA-BB-CC-DD-EE-02".replace("-", ":"))
        assertEquals(setOf("aa:bb:cc:dd:ee:01", "aa:bb:cc:dd:ee:02"), second.bssids)
        assertTrue(settings.isTrustedWifi("Casa", "aa:bb:cc:dd:ee:02"))
        assertFalse(settings.isTrustedWifi("Casa", "aa:bb:cc:dd:ee:99"))

        val trusted = TrustedWifiManager.classify(
            "Casa", "aa:bb:cc:dd:ee:02", settings,
            permissionOk = true, locationOk = true, wifiConnected = true
        )
        assertTrue(trusted is WifiCheckResult.Trusted)
        val otherAp = TrustedWifiManager.classify(
            "Casa", "aa:bb:cc:dd:ee:99", settings,
            permissionOk = true, locationOk = true, wifiConnected = true
        )
        assertTrue(otherAp is WifiCheckResult.Untrusted)
    }

    @Test
    fun unverifiableWifiStatesPauseAutomaticSync() {
        settings.addTrustedWifi("Casa", "aa:bb:cc:dd:ee:01")
        assertTrue(TrustedWifiManager.classify("Casa", "aa:bb:cc:dd:ee:01", settings, true, true, false) is WifiCheckResult.NotWifi)
        assertTrue(TrustedWifiManager.classify("Casa", "aa:bb:cc:dd:ee:01", settings, false, true, true) is WifiCheckResult.PermissionRequired)
        assertTrue(TrustedWifiManager.classify("Casa", "aa:bb:cc:dd:ee:01", settings, true, false, true) is WifiCheckResult.LocationDisabled)
        assertTrue(TrustedWifiManager.classify("<unknown ssid>", "02:00:00:00:00:00", settings, true, true, true) is WifiCheckResult.Redacted)
        assertEquals("Casa", SyncSettings.normalizeSsid("\"Casa\""))
        assertEquals(null, SyncSettings.normalizeSsid("<unknown ssid>"))
        assertEquals(null, SyncSettings.normalizeBssid("02:00:00:00:00:00"))
        assertEquals("aa:bb:cc:dd:ee:01", SyncSettings.normalizeBssid("AA:BB:CC:DD:EE:01"))
    }

    @Test
    fun automaticPolicyRequiresPairedTrustedNotBusy() {
        val trusted = WifiCheckResult.Trusted(WifiIdentity("Casa", "aa:bb:cc:dd:ee:01"))
        val untrusted = WifiCheckResult.Untrusted(null)
        assertTrue(AutoSyncPolicy.shouldAttempt(true, trusted, false))
        assertFalse(AutoSyncPolicy.shouldAttempt(false, trusted, false))
        assertFalse(AutoSyncPolicy.shouldAttempt(true, trusted, true))
        assertFalse(AutoSyncPolicy.shouldAttempt(true, untrusted, false))
        assertFalse(AutoSyncPolicy.shouldAttempt(true, WifiCheckResult.PermissionRequired, false))

        var backgroundSyncRuns = 0
        assertTrue(BackgroundSyncGate.run(trusted) { backgroundSyncRuns++ })
        assertEquals(1, backgroundSyncRuns)
        assertFalse(BackgroundSyncGate.run(untrusted) { backgroundSyncRuns++ })
        assertFalse(BackgroundSyncGate.run(WifiCheckResult.PermissionRequired) { backgroundSyncRuns++ })
        assertEquals(1, backgroundSyncRuns)
    }
}
