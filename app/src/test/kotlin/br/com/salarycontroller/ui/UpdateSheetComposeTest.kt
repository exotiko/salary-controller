package br.com.salarycontroller.ui

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import br.com.salarycontroller.R
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.discovery.DiscoveredServer
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.ServerDiscovery
import br.com.salarycontroller.ui.screens.UpdateSheet
import br.com.salarycontroller.updates.AppVersion
import br.com.salarycontroller.updates.UpdateManifest
import br.com.salarycontroller.updates.UpdateOperations
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdateSheetComposeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        File(app.filesDir, "receipts").listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    @Test
    fun updateSheetHasNoAddressFieldAndRunsDiscoveryCheck() {
        val discovery = object : ServerDiscovery {
            private val servers = listOf(DiscoveredServer("http://192.168.0.10:8080", "server-1"))
            override fun isOnWifi(): Boolean = true
            override fun findAll(): List<DiscoveredServer> = servers
            override fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer? =
                servers.firstOrNull {
                    it.serverId == expectedServerId && it.baseUrl == cachedUrl?.trimEnd('/')
                }
            override fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer? =
                servers.firstOrNull { it.serverId == pinnedServerId }
        }
        val updates = object : UpdateOperations {
            override fun checkForUpdate(baseUrl: String, callback: (Result<UpdateManifest>) -> Unit) {
                callback(Result.success(UpdateManifest(99L, "9.9.0", "app.apk", "a".repeat(64))))
            }

            override fun downloadUpdate(
                baseUrl: String,
                manifest: UpdateManifest,
                currentVersionCode: Long,
                onProgress: (Long, Long?) -> Unit,
                callback: (Result<File>) -> Unit
            ) {
                callback(Result.failure(IllegalStateException("not used")))
            }
        }
        val viewModel = SalaryViewModel(app, SavedStateHandle(), discovery, updates)
        composeRule.setContent {
            SalaryControllerTheme {
                val state by viewModel.uiState.collectAsState()
                UpdateSheet(update = state.update, viewModel = viewModel, onDismiss = {})
            }
        }
        composeRule.onAllNodesWithText("Servidor local (rede local)").assertCountEquals(0)
        composeRule.onAllNodesWithText("Salvar endereço").assertCountEquals(0)
        composeRule.onNodeWithText(
            app.getString(
                R.string.update_installed_version,
                AppVersion.versionName(app),
                AppVersion.versionCode(app)
            )
        ).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.update_check)).assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            viewModel.uiState.value.update.installVisible
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.update_download_install)).assertIsDisplayed()
        composeRule.onNodeWithText(
            app.getString(R.string.update_version_available, "9.9.0", "")
        ).assertIsDisplayed()
    }
}
