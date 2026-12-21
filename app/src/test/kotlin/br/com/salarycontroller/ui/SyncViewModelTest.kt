package br.com.salarycontroller.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
import br.com.salarycontroller.receipts.ReceiptStore
import br.com.salarycontroller.sync.PairingCodeResponse
import br.com.salarycontroller.sync.PairingResponse
import br.com.salarycontroller.sync.SyncApi
import br.com.salarycontroller.sync.SyncHttpException
import br.com.salarycontroller.sync.SyncManager
import br.com.salarycontroller.sync.SyncSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SyncViewModelTest {
    private lateinit var app: Application
    private val stores = ArrayList<ViewModelStore>()
    private lateinit var planner: InstallmentPlanner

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
        app.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        File(app.filesDir, "receipts").listFiles()?.forEach { it.delete() }
    }

    private fun createViewModel(
        discovery: ServerDiscovery? = null,
        syncManager: SyncManager? = null
    ): SalaryViewModel {
        val store = ViewModelStore()
        stores.add(store)
        val factory = viewModelFactory {
            initializer { SalaryViewModel(app, SavedStateHandle(), discovery, null, syncManager) }
        }
        return ViewModelProvider(store, factory)[SalaryViewModel::class.java]
    }

    private fun awaitSyncState(
        viewModel: SalaryViewModel,
        predicate: (SyncUiState) -> Boolean
    ): SyncUiState {
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline) {
            val state = viewModel.uiState.value.sync
            if (predicate(state)) return state
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for sync state: ${viewModel.uiState.value.sync}")
    }

    @Test
    fun syncStateShowsUnpairedStatusAndPinnedIdentityWhenPaired() {
        val unpaired = createViewModel()
        val initial = unpaired.uiState.value.sync
        assertFalse(initial.paired)
        assertNull(initial.pairedServerId)
        assertNull(initial.sharedPairingCode)
        assertEquals(app.getString(R.string.sync_unpaired_status), initial.statusText)
        assertEquals(0, initial.pendingCount)
        assertEquals(0, initial.conflictCount)

        unpaired.syncNow()
        assertEquals(app.getString(R.string.sync_not_paired), runBlocking { unpaired.messages.first() })

        val settings = SyncSettings(app)
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        val paired = createViewModel()
        val state = paired.uiState.value.sync
        assertTrue(state.paired)
        assertEquals("server-1", state.pairedServerId)
    }

    @Test
    fun pairedPhoneShowsSharedPairingCodeClearsItAndForgetsServer() {
        val settings = SyncSettings(app)
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        KnownServerCache(app).save("http://192.168.0.10:8080", "server-1")
        val repository = SalaryRepository(app)
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val discovery = FakeDiscovery()
        val api = FakeSyncApi()
        val manager = SyncManager(app, repository, settings, discovery) { api }
        val viewModel = createViewModel(discovery, manager)
        try {
            viewModel.showPairingCodeForNewDevice()
            val shown = awaitSyncState(viewModel) { it.sharedPairingCode != null }
            assertEquals("123456", shown.sharedPairingCode)
            assertEquals(10, shown.sharedPairingCodeValidMinutes)
            assertTrue(shown.sharedPairingCodeExpiresAtMillis!! > System.currentTimeMillis())
            assertFalse(shown.busy)
            assertEquals("tok", api.pairingCodeToken)
            assertEquals(app.getString(R.string.sync_pairing_code_shown), shown.statusText)

            viewModel.clearSharedPairingCode()
            val cleared = viewModel.uiState.value.sync
            assertNull(cleared.sharedPairingCode)
            assertNull(cleared.sharedPairingCodeExpiresAtMillis)
            assertNull(cleared.sharedPairingCodeValidMinutes)
            assertTrue(cleared.paired)
            assertTrue(
                cleared.statusText != app.getString(R.string.sync_pairing_code_shown)
            )

            api.pairingCodeResponse = PairingCodeResponse("222222", 0)
            viewModel.showPairingCodeForNewDevice()
            val expiring = awaitSyncState(viewModel) { it.sharedPairingCode == "222222" }
            assertTrue(expiring.sharedPairingCodeExpiresAtMillis != null)
            viewModel.expireSharedPairingCode()
            assertNull(viewModel.uiState.value.sync.sharedPairingCode)

            viewModel.forgetServer()
            val forgotten = viewModel.uiState.value.sync
            assertFalse(forgotten.paired)
            assertNull(forgotten.pairedServerId)
            assertNull(forgotten.sharedPairingCode)
            assertFalse(settings.isPaired())
            assertNull(settings.getPinnedServerId())
            assertNull(KnownServerCache(app).get())
            assertEquals("Ana", repository.getProfile().personName)
            var latestMessage = ""
            runBlocking {
                while (true) {
                    latestMessage = viewModel.messages.first()
                    if (latestMessage == app.getString(R.string.sync_forgotten)) break
                }
            }
            assertEquals(app.getString(R.string.sync_forgotten), latestMessage)
        } finally {
            repository.close()
        }
    }

    @Test
    fun pairingCodeFailureIsShownWithoutDisplayingCode() {
        val settings = SyncSettings(app)
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        val repository = SalaryRepository(app)
        val discovery = FakeDiscovery()
        val api = FakeSyncApi()
        api.pairingCodeHandler = { throw SyncHttpException(401, "unauthorized") }
        val manager = SyncManager(app, repository, settings, discovery) { api }
        val viewModel = createViewModel(discovery, manager)
        try {
            viewModel.showPairingCodeForNewDevice()
            val state = awaitSyncState(viewModel) {
                !it.busy && it.statusText.contains(app.getString(R.string.sync_pairing_code_failed, "unauthorized"))
            }
            assertNull(state.sharedPairingCode)
            assertTrue(state.statusText.contains("Não foi possível gerar o código"))
        } finally {
            repository.close()
        }
    }

    @Test
    fun syncReportsPinnedServerNotFoundWithoutContactingServer() {
        val settings = SyncSettings(app)
        settings.savePairing("tok", "dev", "Celular A", "server-a")
        val discovery = FakeDiscovery(
            servers = listOf(DiscoveredServer("http://192.168.0.30:8080", "server-b"))
        )
        val viewModel = createViewModel(discovery)
        viewModel.syncNow()
        val state = awaitSyncState(viewModel) {
            !it.busy && it.statusText.contains("Servidor pareado não encontrado")
        }
        assertTrue(state.statusText.contains(app.getString(R.string.sync_paired_server_not_found)))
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

    private class FakeDiscovery(
        var onWifi: Boolean = true,
        var servers: List<DiscoveredServer> = listOf(
            DiscoveredServer("http://192.168.0.10:8080", "server-1")
        )
    ) : ServerDiscovery {
        override fun isOnWifi(): Boolean = onWifi

        override fun findAll(): List<DiscoveredServer> = if (onWifi) servers else emptyList()

        override fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer? =
            if (onWifi) servers.firstOrNull {
                it.serverId == expectedServerId && it.baseUrl == cachedUrl?.trimEnd('/')
            } else null

        override fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer? {
            if (!onWifi) return null
            validateCached(cachedUrl, pinnedServerId)?.let { return it }
            return findAll().firstOrNull { it.serverId == pinnedServerId }
        }
    }

    private class FakeSyncApi : SyncApi {
        var pairingCodeResponse = PairingCodeResponse("123456", 600)
        var pairingCodeHandler: ((String) -> PairingCodeResponse)? = null
        var pairingCodeToken: String? = null

        override fun pair(code: String, deviceLabel: String): PairingResponse =
            PairingResponse("tok", "dev", false, "server-1")

        override fun requestPairingCode(token: String): PairingCodeResponse {
            pairingCodeToken = token
            return pairingCodeHandler?.invoke(token) ?: pairingCodeResponse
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
