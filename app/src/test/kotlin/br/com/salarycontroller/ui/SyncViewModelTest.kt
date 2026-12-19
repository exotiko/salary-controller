package br.com.salarycontroller.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import br.com.salarycontroller.R
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.receipts.ReceiptStore
import br.com.salarycontroller.sync.SyncSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SyncViewModelTest {
    private lateinit var app: Application
    private val stores = ArrayList<ViewModelStore>()
    private lateinit var planner: InstallmentPlanner

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences("app_updates", Context.MODE_PRIVATE).edit().clear().apply()
        File(app.filesDir, "receipts").listFiles()?.forEach { it.delete() }
        val json = javaClass.classLoader.getResourceAsStream("manaus_2027.json")!!.use { input ->
            String(input.readAllBytes(), Charsets.UTF_8)
        }
        planner = InstallmentPlanner(CalendarEngine.fromJson(json))
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        File(app.filesDir, "receipts").listFiles()?.forEach { it.delete() }
    }

    private fun createViewModel(): SalaryViewModel {
        val store = ViewModelStore()
        stores.add(store)
        val factory = viewModelFactory {
            initializer { SalaryViewModel(app, SavedStateHandle()) }
        }
        return ViewModelProvider(store, factory)[SalaryViewModel::class.java]
    }

    @Test
    fun syncSettingsDefaultsValidateAddressAndReportUnpairedStatus() {
        val viewModel = createViewModel()
        val initial = viewModel.uiState.value.sync
        assertFalse(initial.paired)
        assertEquals("http://192.168.15.3:8080", initial.serverUrlInput)
        assertEquals(app.getString(R.string.sync_unpaired_status), initial.statusText)
        assertEquals(0, initial.pendingCount)
        assertEquals(0, initial.conflictCount)

        viewModel.syncServerUrlInputChanged("http://8.8.8.8:8080")
        viewModel.saveSyncAddress()
        assertTrue(viewModel.uiState.value.sync.statusText.contains("rede local"))
        assertEquals("http://192.168.15.3:8080", SyncSettings(app).getServerUrl())

        viewModel.syncServerUrlInputChanged("192.168.0.20:9090")
        viewModel.saveSyncAddress()
        assertEquals("http://192.168.0.20:9090", viewModel.uiState.value.sync.serverUrlInput)
        assertEquals("http://192.168.0.20:9090", SyncSettings(app).getServerUrl())

        viewModel.syncNow()
        assertEquals(app.getString(R.string.sync_not_paired), runBlocking { viewModel.messages.first() })
    }

    @Test
    fun pairingResponseShowsReferenceUploadOrJoinReplacementPrompt() {
        val viewModel = createViewModel()
        viewModel.handlePairingResponse(false)
        var sync = viewModel.uiState.value.sync
        assertTrue(sync.pairPromptVisible)
        assertEquals(SalaryViewModel.PAIR_MODE_REFERENCE, sync.pendingPairingMode)
        assertTrue(sync.paired)
        viewModel.cancelPairPrompt()
        assertFalse(viewModel.uiState.value.sync.pairPromptVisible)
        assertFalse(viewModel.uiState.value.sync.paired)

        viewModel.handlePairingResponse(true)
        sync = viewModel.uiState.value.sync
        assertTrue(sync.pairPromptVisible)
        assertEquals(SalaryViewModel.PAIR_MODE_JOIN, sync.pendingPairingMode)
        assertEquals(app.getString(R.string.sync_join_prompt_title), sync.statusText)
    }

    @Test
    fun conflictsAppearInSyncStateAndResolveUsingOtherPhone() {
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

        val viewModel = createViewModel()
        val sync = viewModel.uiState.value.sync
        assertEquals(1, sync.conflictCount)
        assertEquals(1, sync.conflicts.size)
        val item = sync.conflicts.single()
        assertEquals("installment", item.entityType)
        assertEquals("overlap", item.kind)
        assertTrue(item.serverRowJson!!.contains("UNPAID"))
        assertTrue(item.localPayloadJson.contains("RECEIVED"))

        viewModel.resolveConflict(item, keepLocal = false)
        val after = viewModel.uiState.value.sync
        assertEquals(0, after.conflictCount)
        assertTrue(after.conflicts.isEmpty())
        val check = SalaryRepository(app)
        try {
            assertEquals("UNPAID", check.getInstallment(plan.id)!!.status)
        } finally {
            check.close()
        }
        val message = runBlocking { viewModel.messages.first() }
        assertEquals(app.getString(R.string.sync_conflict_used_remote), message)
    }
}
