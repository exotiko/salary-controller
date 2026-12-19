package br.com.salarycontroller.ui

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import br.com.salarycontroller.R
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.sync.SyncSettings
import br.com.salarycontroller.ui.screens.ConflictDialog
import br.com.salarycontroller.ui.screens.SyncSheet
import org.json.JSONArray
import org.json.JSONObject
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
class SyncUiComposeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        File(app.filesDir, "receipts").listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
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

        viewModel.handlePairingResponse(true)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(app.getString(R.string.sync_join_prompt_title))[0].assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_join_prompt_message)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.sync_confirm_join)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.cancel)).assertIsDisplayed()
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
}
