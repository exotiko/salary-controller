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
import androidx.work.Configuration
import androidx.work.WorkManager
import br.com.salarycontroller.R
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.discovery.DiscoveredServer
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.ServerDiscovery
import br.com.salarycontroller.sync.PairingCodeResponse
import br.com.salarycontroller.sync.PairingResponse
import br.com.salarycontroller.sync.SyncApi
import br.com.salarycontroller.sync.SyncManager
import br.com.salarycontroller.sync.SyncSettings
import br.com.salarycontroller.ui.screens.ConflictDialog
import br.com.salarycontroller.ui.screens.SyncSheet
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SyncUiComposeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        File(app.filesDir, "receipts").listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    @Test
    fun syncSheetShowsPairingControlsTrustedWifiAndManualSync() {
        val viewModel = SalaryViewModel(app, SavedStateHandle())
        composeRule.setContent {
            SalaryControllerTheme {
                val state by viewModel.uiState.collectAsState()
                SyncSheet(sync = state.sync, viewModel = viewModel, onDismiss = {})
            }
        }
        composeRule.onNodeWithText(app.getString(R.string.sync_title)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_pairing_code_label)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_pair_button)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_wifi_add_current)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.sync_sync_now)).assertExists()
        composeRule.onAllNodesWithText(app.getString(R.string.sync_show_pairing_code)).assertCountEquals(0)

        viewModel.handlePairingResponse(true)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(app.getString(R.string.sync_join_prompt_title))[0].assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_join_prompt_message)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_confirm_join)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.cancel)).assertIsDisplayed()
    }

    @Test
    fun pairedSyncSheetShowsServerIdSharedPairingCodeAndForgetConfirmation() {
        val settings = SyncSettings(app)
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        KnownServerCache(app).save("http://192.168.0.10:8080", "server-1")
        val repository = SalaryRepository(app)
        val discovery = ComposeFakeDiscovery()
        val api = ComposeFakeSyncApi()
        val manager = SyncManager(app, repository, settings, discovery) { api }
        val viewModel = SalaryViewModel(app, SavedStateHandle(), discovery, null, manager)
        try {
            composeRule.setContent {
                SalaryControllerTheme {
                    val state by viewModel.uiState.collectAsState()
                    SyncSheet(sync = state.sync, viewModel = viewModel, onDismiss = {})
                }
            }
            composeRule.onNodeWithText(app.getString(R.string.sync_paired_status)).assertIsDisplayed()
            composeRule.onNodeWithText(
                app.getString(R.string.sync_server_identity, "server-1")
            ).assertIsDisplayed()
            composeRule.onNodeWithText(app.getString(R.string.sync_show_pairing_code)).assertIsDisplayed()
            composeRule.onNodeWithText(app.getString(R.string.sync_forget_server)).assertIsDisplayed()

            composeRule.runOnIdle { viewModel.showPairingCodeForNewDevice() }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                viewModel.uiState.value.sync.sharedPairingCode == "123456"
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("123456").assertIsDisplayed()
            composeRule.onNodeWithText(
                app.getString(R.string.sync_pairing_code_validity, 10)
            ).assertIsDisplayed()

            composeRule.onNodeWithText(app.getString(R.string.sync_forget_server)).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(app.getString(R.string.sync_forget_title)).assertIsDisplayed()
            composeRule.onNodeWithText(app.getString(R.string.sync_forget_message)).assertIsDisplayed()
            composeRule.onNodeWithText(app.getString(R.string.sync_forget_confirm)).performClick()
            composeRule.waitForIdle()

            assertFalse(viewModel.uiState.value.sync.paired)
            assertFalse(settings.isPaired())
            composeRule.onNodeWithText(app.getString(R.string.sync_pairing_code_label)).assertIsDisplayed()
        } finally {
            repository.close()
        }
    }

    @Test
    fun conflictDialogShowsBothVersionsAndBothChoices() {
        val json = javaClass.classLoader.getResourceAsStream("manaus_2027.json")!!.use { input ->
            String(input.readAllBytes(), Charsets.UTF_8)
        }
        val planner = InstallmentPlanner(CalendarEngine.fromJson(json))
        val repository = SalaryRepository(app)
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 9, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.resetSyncQueueAfterBootstrap()
        repository.markReceived(plan.id, 9500L, "2027-09-15")
        val op = repository.listPendingOps().single()
        val serverRow = JSONObject()
            .put("id", plan.id).put("employee_id", employeeId)
            .put("year", 2027).put("month", 9).put("sequence", 1)
            .put("nominal_date", "2027-09-15").put("due_date", "2027-09-15")
            .put("expected_cents", 10000).put("status", "UNPAID")
            .put("actual_cents", JSONObject.NULL).put("received_date", JSONObject.NULL)
            .put("calendar_dataset_id", "manaus-2027").put("calendar_version", 1)
            .put("transport_week_start", "2027-09-01").put("transport_week_business_days", 11)
            .put("transport_daily_cents", 1000)
            .put("created_at", "2026-01-01").put("updated_at", "2026-01-01").put("revision", 8)
        val conflict = JSONObject()
            .put("status", "conflict").put("op_id", op.opId)
            .put("entity_type", "installment").put("entity_id", plan.id)
            .put("conflict", JSONObject()
                .put("kind", "overlap").put("message", "Os dois celulares alteraram o pagamento")
                .put("server_revision", 8L).put("server_row", serverRow)
                .put("server_deleted", false)
                .put("conflicting_fields", JSONArray().put("status").put("actual_cents").put("received_date")))
        repository.markOpConflict(op, conflict.toString())
        repository.close()

        val viewModel = SalaryViewModel(app, SavedStateHandle())
        val item = viewModel.uiState.value.sync.conflicts.single()
        composeRule.setContent {
            SalaryControllerTheme {
                ConflictDialog(item = item, viewModel = viewModel, onDismiss = {})
            }
        }
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_title)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_local)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_other)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_keep_local)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_keep_remote)).assertIsDisplayed()
        composeRule.onNodeWithText("95,00", substring = true).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_status_received)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_status_unpaid)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.sync_conflict_keep_remote)).performClick()
        composeRule.waitForIdle()
    }

    private class ComposeFakeDiscovery : ServerDiscovery {
        private val servers = listOf(DiscoveredServer("http://192.168.0.10:8080", "server-1"))

        override fun isOnWifi(): Boolean = true

        override fun findAll(): List<DiscoveredServer> = servers

        override fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer? =
            servers.firstOrNull {
                it.serverId == expectedServerId && it.baseUrl == cachedUrl?.trimEnd('/')
            }

        override fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer? {
            validateCached(cachedUrl, pinnedServerId)?.let { return it }
            return servers.firstOrNull { it.serverId == pinnedServerId }
        }
    }

    private class ComposeFakeSyncApi : SyncApi {
        override fun pair(code: String, deviceLabel: String): PairingResponse =
            PairingResponse("tok", "dev", false, "server-1")

        override fun requestPairingCode(token: String): PairingCodeResponse {
            assertEquals("tok", token)
            return PairingCodeResponse("123456", 600)
        }

        override fun bootstrap(token: String, snapshot: JSONObject): JSONObject =
            JSONObject().put("initialized", true).put("latestRevision", 1)

        override fun push(token: String, ops: JSONArray): JSONObject =
            JSONObject().put("results", JSONArray())

        override fun pull(token: String, since: Long): JSONObject =
            JSONObject().put("initialized", true).put("latestRevision", 1)

        override fun uploadReceipt(
            token: String,
            sha256: String,
            mimeType: String,
            file: File
        ): JSONObject = JSONObject().put("sha256", sha256)

        override fun downloadReceipt(token: String, sha256: String, destination: File): File =
            destination
    }
}
