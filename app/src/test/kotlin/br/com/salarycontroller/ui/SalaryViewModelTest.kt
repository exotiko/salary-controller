package br.com.salarycontroller.ui

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import br.com.salarycontroller.R
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.DailyWorkDay
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.data.WorkMode
import br.com.salarycontroller.discovery.DiscoveredServer
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.ServerDiscovery
import br.com.salarycontroller.updates.UpdateManifest
import br.com.salarycontroller.updates.UpdateOperations
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
class SalaryViewModelTest {
    private lateinit var app: Application
    private val stores = ArrayList<ViewModelStore>()
    private lateinit var planner: InstallmentPlanner

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        val json = javaClass.classLoader!!.getResourceAsStream("manaus_2027.json")!!.use { input ->
            String(input.readAllBytes(), Charsets.UTF_8)
        }
        planner = InstallmentPlanner(CalendarEngine.fromJson(json))
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun createViewModel(
        handle: SavedStateHandle = SavedStateHandle(),
        discovery: ServerDiscovery? = null,
        updates: UpdateOperations? = null,
        cache: KnownServerCache? = null
    ): SalaryViewModel {
        val store = ViewModelStore()
        stores.add(store)
        val factory = viewModelFactory {
            initializer { SalaryViewModel(app, handle, discovery, updates, null, cache) }
        }
        return ViewModelProvider(store, factory)[SalaryViewModel::class.java]
    }

    private fun awaitUpdateState(
        viewModel: SalaryViewModel,
        predicate: (UpdateUiState) -> Boolean
    ): UpdateUiState {
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline) {
            val state = viewModel.uiState.value.update
            if (predicate(state)) return state
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for update state: ${viewModel.uiState.value.update}")
    }

    private fun <T> readRepository(block: (SalaryRepository) -> T): T {
        val repository = SalaryRepository(app)
        try {
            return block(repository)
        } finally {
            repository.close()
        }
    }

    private fun saveMonthlyProfile() {
        val repository = SalaryRepository(app)
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        repository.close()
    }

    @Test
    fun initialStateExposesActiveProfileAndDefaults() {
        val repository = SalaryRepository(app)
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        repository.close()

        val viewModel = createViewModel()
        val state = viewModel.uiState.value
        assertEquals("Ana", state.profile?.personName)
        assertEquals(1, state.employees.size)
        assertTrue(state.installments.isEmpty())
        assertTrue(state.dailyDays.isEmpty())
        assertEquals(initialCalendarMonth(), state.selectedMonth)
        assertEquals(app.getString(R.string.update_status_initial), state.update.statusText)
        assertTrue(state.update.statusText.isNotEmpty())
        assertEquals(null, state.fatalError)
    }

    @Test
    fun restoresSelectedMonthAndExpandedIdsFromSavedState() {
        val repository = SalaryRepository(app)
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        repository.close()
        val handle = SavedStateHandle(
            mapOf(
                SalaryViewModel.KEY_SELECTED_MONTH to "2027-05",
                SalaryViewModel.KEY_EXPANDED_INSTALLMENTS to arrayListOf("inst-1", "inst-2"),
                SalaryViewModel.KEY_EXPANDED_DAILY_DAYS to arrayListOf("day-1")
            )
        )

        val viewModel = createViewModel(handle)
        val state = viewModel.uiState.value
        assertEquals(YearMonth.of(2027, 5), state.selectedMonth)
        assertEquals(setOf("inst-1", "inst-2"), state.expandedInstallmentIds)
        assertEquals(setOf("day-1"), state.expandedDailyDayIds)

        viewModel.selectMonth(YearMonth.of(2027, 8))
        assertEquals("2027-08", handle.get<String>(SalaryViewModel.KEY_SELECTED_MONTH))
        viewModel.toggleInstallmentExpanded("inst-3")
        assertEquals(setOf("inst-1", "inst-2", "inst-3"), viewModel.uiState.value.expandedInstallmentIds)
        assertEquals(
            setOf("inst-1", "inst-2", "inst-3"),
            handle.get<ArrayList<String>>(SalaryViewModel.KEY_EXPANDED_INSTALLMENTS)?.toSet()
        )
        viewModel.toggleDailyDayExpanded("day-1")
        assertTrue(viewModel.uiState.value.expandedDailyDayIds.isEmpty())
    }

    @Test
    fun startupRefreshesUnpaidFutureInstallmentSnapshots() {
        val repository = SalaryRepository(app)
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val oldPlans = planner.planMonth(2027, 5, 10000L, 20000L, 1000L, repository.getActiveEmployeeId())
        repository.syncPlannedInstallments(oldPlans)
        repository.saveProfile("Ana", 15000L, 25000L, 2000L, 9, 0)
        repository.close()

        val viewModel = createViewModel()
        val installments = viewModel.uiState.value.installments
        assertEquals(2, installments.size)
        assertEquals(setOf(15000L, 25000L), installments.map { it.expectedCents }.toSet())
        assertEquals(2000L, installments.first().transportDailyCents)
    }

    // ----- Task 2.5: monthly actions -----

    @Test
    fun generateMonthCreatesInstallmentsSchedulesRemindersAndReportsSuccess() {
        saveMonthlyProfile()
        val viewModel = createViewModel()
        val month = YearMonth.of(2027, 6)
        val result = viewModel.generateMonth(month)
        assertTrue(result.exceptionOrNull()?.message, result.isSuccess)
        val state = viewModel.uiState.value
        assertEquals(listOf(10000L, 20000L), state.installments.map { it.expectedCents })
        assertEquals(setOf(2027 to 6), state.installments.map { it.year to it.month }.toSet())
        readRepository { repository ->
            assertEquals(4, repository.listEnabledReminders().size)
        }
        val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertEquals(4, Shadows.shadowOf(alarms).scheduledAlarms.size)
        val message = runBlocking { viewModel.messages.first() }
        assertEquals(app.getString(R.string.month_generate_success, formatMonthYear(month)), message)
        assertFalse(viewModel.generateMonth(YearMonth.of(2028, 1)).isSuccess)
    }

    @Test
    fun recordAndReopenPaymentUpdateStatusDateAndReminders() {
        saveMonthlyProfile()
        val viewModel = createViewModel()
        assertTrue(viewModel.generateMonth(YearMonth.of(2027, 6)).isSuccess)
        val installmentId = viewModel.uiState.value.installments.first().id
        val receivedDate = LocalDate.of(2027, 6, 15)

        val payResult = viewModel.recordInstallmentPayment(installmentId, 12345L, receivedDate)
        assertTrue(payResult.isSuccess)
        val paid = viewModel.uiState.value.installments.first { it.id == installmentId }
        assertEquals("RECEIVED", paid.status)
        assertEquals(12345L, paid.actualCents)
        assertEquals("2027-06-15", paid.receivedDate)
        readRepository { repository ->
            assertTrue(repository.listEnabledReminders().none { it.installmentId == installmentId })
        }

        val reopenResult = viewModel.reopenInstallment(installmentId)
        assertTrue(reopenResult.isSuccess)
        val reopened = viewModel.uiState.value.installments.first { it.id == installmentId }
        assertEquals("UNPAID", reopened.status)
        assertNull(reopened.actualCents)
        assertNull(reopened.receivedDate)
        readRepository { repository ->
            assertTrue(repository.listEnabledReminders().any { it.installmentId == installmentId })
        }
    }

    @Test
    fun absencesPersistReduceTransportAndAreBlockedAfterPayment() {
        saveMonthlyProfile()
        val viewModel = createViewModel()
        assertTrue(viewModel.generateMonth(YearMonth.of(2027, 6)).isSuccess)
        val installmentId = viewModel.uiState.value.installments.first().id

        val selection = viewModel.absenceSelection(installmentId).getOrThrow()
        assertTrue(selection.businessDays.isNotEmpty())
        assertTrue(selection.selectedDates.isEmpty())
        val absenceDate = selection.businessDays.first().toString()
        val before = viewModel.uiState.value.installments.first { it.id == installmentId }
        val beforeTransport = InstallmentPlanner.transportCents(
            before.transportWeekBusinessDays, before.absenceCount, before.transportDailyCents
        )

        assertTrue(viewModel.saveAbsences(installmentId, setOf(absenceDate)).isSuccess)
        val withAbsence = viewModel.uiState.value.installments.first { it.id == installmentId }
        assertEquals(1, withAbsence.absenceCount)
        val afterTransport = InstallmentPlanner.transportCents(
            withAbsence.transportWeekBusinessDays, withAbsence.absenceCount, withAbsence.transportDailyCents
        )
        assertEquals(beforeTransport - withAbsence.transportDailyCents, afterTransport)
        readRepository { repository ->
            assertEquals(listOf(absenceDate), repository.listAbsenceDates(installmentId))
        }

        assertTrue(viewModel.saveAbsences(installmentId, emptySet()).isSuccess)
        assertEquals(0, viewModel.uiState.value.installments.first { it.id == installmentId }.absenceCount)

        assertTrue(viewModel.recordInstallmentPayment(installmentId, 1000L, LocalDate.of(2027, 6, 15)).isSuccess)
        val blocked = viewModel.absenceSelection(installmentId)
        assertTrue(blocked.isFailure)
        assertEquals(app.getString(R.string.absence_not_unpaid), blocked.exceptionOrNull()?.message)
    }

    private fun registerPngReceiptUri(authority: String): Uri {
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor? = null
            override fun getType(uri: Uri): String = "image/png"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?
            ): Int = 0
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = null
        }
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val uri = Uri.parse("content://$authority/recibo.png")
        val png = byteArrayOf(
            0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4
        )
        Shadows.shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png))
        return uri
    }

    @Test
    fun receiptAttachAndRemoveStayOwnedByInstallment() {
        saveMonthlyProfile()
        val viewModel = createViewModel()
        assertTrue(viewModel.generateMonth(YearMonth.of(2027, 6)).isSuccess)
        val installmentId = viewModel.uiState.value.installments.first().id
        val uri = registerPngReceiptUri("br.com.salarycontroller.testreceipts")

        val importResult = viewModel.importInstallmentReceipt(installmentId, uri)
        assertTrue(importResult.exceptionOrNull()?.message, importResult.isSuccess)
        val receipts = viewModel.uiState.value.installmentReceipts[installmentId].orEmpty()
        assertEquals(1, receipts.size)
        assertEquals("image/png", receipts.first().mimeType)
        assertTrue(viewModel.uiState.value.dailyPaymentReceipts.isEmpty())
        readRepository { repository ->
            assertEquals(1, repository.listReceipts(installmentId).size)
            assertTrue(repository.listDailyPaymentReceipts(receipts.first().dailyPaymentId ?: "").isEmpty())
        }

        val removed = viewModel.removeReceipt(receipts.first())
        assertTrue(removed.isSuccess)
        assertTrue(viewModel.uiState.value.installmentReceipts[installmentId].isNullOrEmpty())
        readRepository { repository ->
            assertTrue(repository.listReceipts(installmentId).isEmpty())
        }
    }

    // ----- Task 2.6: daily actions -----

    private fun saveDailyProfile(dailyRate: Long = 12000L, transport: Long = 1000L) {
        val repository = SalaryRepository(app)
        repository.saveProfile("Ana", 10000L, 20000L, transport, 9, 0, WorkMode.DAILY, dailyRate)
        repository.close()
    }

    @Test
    fun dailyDayLifecycleTransitionsAndSnapshotPricing() {
        saveDailyProfile()
        val viewModel = createViewModel()
        assertTrue(viewModel.addDailyDay(LocalDate.of(2027, 1, 5), DailyWorkDay.PLANNED).isSuccess)
        assertTrue(viewModel.addDailyDay(LocalDate.of(2027, 1, 6), DailyWorkDay.WORKED).isSuccess)
        val days = viewModel.uiState.value.dailyDays
        assertEquals(2, days.size)
        val planned = days.first { it.workDate == "2027-01-05" }
        val worked = days.first { it.workDate == "2027-01-06" }
        assertEquals(DailyWorkDay.PLANNED, planned.status)
        assertEquals(13000L, planned.expectedTotalCents)
        assertEquals(DailyWorkDay.WORKED, worked.status)
        assertFalse(viewModel.addDailyDay(LocalDate.of(2027, 1, 5), DailyWorkDay.WORKED).isSuccess)

        assertTrue(viewModel.rescheduleDailyDay(planned.id, LocalDate.of(2027, 1, 7)).isSuccess)
        var updated = viewModel.uiState.value.dailyDays.first { it.id == planned.id }
        assertEquals("2027-01-07", updated.workDate)
        assertEquals(DailyWorkDay.PLANNED, updated.status)

        assertTrue(viewModel.cancelDailyDay(planned.id).isSuccess)
        updated = viewModel.uiState.value.dailyDays.first { it.id == planned.id }
        assertEquals(DailyWorkDay.CANCELLED, updated.status)
        assertTrue(viewModel.rescheduleDailyDay(planned.id, LocalDate.of(2027, 1, 8)).isSuccess)
        updated = viewModel.uiState.value.dailyDays.first { it.id == planned.id }
        assertEquals("2027-01-08", updated.workDate)
        assertEquals(DailyWorkDay.PLANNED, updated.status)

        assertTrue(viewModel.markDailyDayWorked(planned.id).isSuccess)
        updated = viewModel.uiState.value.dailyDays.first { it.id == planned.id }
        assertEquals(DailyWorkDay.WORKED, updated.status)
        assertFalse(viewModel.rescheduleDailyDay(planned.id, LocalDate.of(2027, 1, 9)).isSuccess)
        assertFalse(viewModel.cancelDailyDay(planned.id).isSuccess)
    }

    @Test
    fun dailyGroupedPaymentReopenReleasesDaysAndRemovesReceipts() {
        saveDailyProfile()
        val viewModel = createViewModel()
        assertTrue(viewModel.addDailyDay(LocalDate.of(2027, 1, 6), DailyWorkDay.WORKED).isSuccess)
        assertTrue(viewModel.addDailyDay(LocalDate.of(2027, 1, 7), DailyWorkDay.WORKED).isSuccess)
        assertTrue(viewModel.addDailyDay(LocalDate.of(2027, 1, 8), DailyWorkDay.PLANNED).isSuccess)
        val days = viewModel.uiState.value.dailyDays
        val first = days.first { it.workDate == "2027-01-06" }
        val second = days.first { it.workDate == "2027-01-07" }
        val planned = days.first { it.workDate == "2027-01-08" }

        val payResult = viewModel.recordDailyPayment(
            listOf(first.id, second.id), 25500L, LocalDate.of(2027, 1, 7)
        )
        assertTrue(payResult.exceptionOrNull()?.message, payResult.isSuccess)
        val stateAfterPay = viewModel.uiState.value
        val paidFirst = stateAfterPay.dailyDays.first { it.id == first.id }
        val paidSecond = stateAfterPay.dailyDays.first { it.id == second.id }
        assertTrue(paidFirst.isPaid && paidSecond.isPaid)
        assertEquals(paidFirst.paymentId, paidSecond.paymentId)
        assertEquals(2, paidFirst.paymentDayCount)
        assertEquals(25500L, paidFirst.paymentActualCents)
        assertEquals("2027-01-07", paidFirst.paymentReceivedDate)
        assertEquals(DailyWorkDay.PLANNED, stateAfterPay.dailyDays.first { it.id == planned.id }.status)
        val paymentMessage = runBlocking {
            repeat(3) { viewModel.messages.first() }
            viewModel.messages.first()
        }
        assertEquals(app.getString(R.string.daily_payment_recorded), paymentMessage)

        val paymentId = paidFirst.paymentId!!
        assertFalse(viewModel.recordDailyPayment(listOf(first.id), 100L, LocalDate.of(2027, 1, 8)).isSuccess)

        val uri = registerPngReceiptUri("br.com.salarycontroller.testdailyreceipts")
        val receiptResult = viewModel.importDailyPaymentReceipt(paymentId, uri)
        assertTrue(receiptResult.exceptionOrNull()?.message, receiptResult.isSuccess)
        val receipts = viewModel.uiState.value.dailyPaymentReceipts[paymentId].orEmpty()
        assertEquals(1, receipts.size)
        assertTrue(viewModel.uiState.value.installmentReceipts.isEmpty())
        val receiptFile = java.io.File(app.filesDir, "receipts/" + receipts.first().relativePath)
        assertTrue(receiptFile.isFile)

        val reopenResult = viewModel.reopenDailyPayment(paymentId)
        assertTrue(reopenResult.exceptionOrNull()?.message, reopenResult.isSuccess)
        val stateAfterReopen = viewModel.uiState.value
        assertTrue(stateAfterReopen.dailyDays.first { it.id == first.id }.paymentId == null)
        assertTrue(stateAfterReopen.dailyDays.first { it.id == second.id }.paymentId == null)
        assertTrue(stateAfterReopen.dailyPaymentReceipts.isEmpty())
        assertFalse(receiptFile.exists())
        readRepository { repository ->
            assertNull(repository.getDailyPayment(paymentId))
            assertTrue(repository.listDailyPaymentReceipts(paymentId).isEmpty())
        }
    }

    // ----- Task 2.7: employee, profile, and update actions -----

    @Test
    fun profileSaveRefreshesSnapshotsReschedulesRemindersAndModeSwitchPausesThem() {
        saveMonthlyProfile()
        val viewModel = createViewModel()
        assertTrue(viewModel.generateMonth(YearMonth.of(2027, 6)).isSuccess)
        val profile = viewModel.uiState.value.profile!!

        val saved = viewModel.saveProfile(
            profile.id, "Ana Maria", 15000L, 25000L, 2000L, 8, 30, WorkMode.MONTHLY, 0L
        )
        assertTrue(saved.exceptionOrNull()?.message, saved.isSuccess)
        val state = viewModel.uiState.value
        assertEquals("Ana Maria", state.profile?.personName)
        assertEquals(8, state.profile?.reminderHour)
        assertEquals(30, state.profile?.reminderMinute)
        assertEquals(setOf(15000L, 25000L), state.installments.map { it.expectedCents }.toSet())
        assertEquals(2000L, state.installments.first().transportDailyCents)
        readRepository { repository ->
            val reminders = repository.listEnabledReminders()
            assertEquals(4, reminders.size)
            assertTrue(reminders.all { it.triggerAt.contains("T12:30:00Z") })
        }

        val toDaily = viewModel.saveProfile(
            profile.id, "Ana Maria", 15000L, 25000L, 2000L, 8, 30, WorkMode.DAILY, 12000L
        )
        assertTrue(toDaily.exceptionOrNull()?.message, toDaily.isSuccess)
        assertEquals(WorkMode.DAILY, viewModel.uiState.value.profile?.workMode)
        assertEquals(2, viewModel.uiState.value.installments.size)
        readRepository { repository ->
            assertTrue(repository.listEnabledReminders().isEmpty())
            assertEquals(2, repository.listInstallments(profile.id).size)
        }
    }

    @Test
    fun dailyProfileSaveUpdatesOpenSnapshotsButKeepsPaidSnapshot() {
        saveDailyProfile(12000L, 1000L)
        val viewModel = createViewModel()
        assertTrue(viewModel.addDailyDay(LocalDate.of(2027, 1, 6), DailyWorkDay.WORKED).isSuccess)
        assertTrue(viewModel.addDailyDay(LocalDate.of(2027, 1, 7), DailyWorkDay.PLANNED).isSuccess)
        val days = viewModel.uiState.value.dailyDays
        val worked = days.first { it.workDate == "2027-01-06" }
        val planned = days.first { it.workDate == "2027-01-07" }
        assertTrue(viewModel.recordDailyPayment(listOf(worked.id), 13000L, LocalDate.of(2027, 1, 6)).isSuccess)
        val profile = viewModel.uiState.value.profile!!

        val saved = viewModel.saveProfile(
            profile.id, "Ana", 10000L, 20000L, 2000L, 9, 0, WorkMode.DAILY, 15000L
        )
        assertTrue(saved.exceptionOrNull()?.message, saved.isSuccess)
        val updated = viewModel.uiState.value
        val paidDay = updated.dailyDays.first { it.id == worked.id }
        assertEquals(13000L, paidDay.expectedTotalCents)
        val openDay = updated.dailyDays.first { it.id == planned.id }
        assertEquals(17000L, openDay.expectedTotalCents)
        assertEquals(15000L, updated.profile?.dailyRateCents)
        assertEquals(2000L, updated.profile?.transportDailyCents)
    }

    @Test
    fun employeeAddSwitchRemoveAndLastEmployeeGuard() {
        saveMonthlyProfile()
        val viewModel = createViewModel()
        val anaId = viewModel.uiState.value.profile!!.id

        val added = viewModel.addEmployee("Bruno", 50000L, 60000L, 2000L, 8, 0, WorkMode.MONTHLY, 0L)
        assertTrue(added.exceptionOrNull()?.message, added.isSuccess)
        var state = viewModel.uiState.value
        assertEquals(2, state.employees.size)
        assertEquals("Bruno", state.profile?.personName)
        val brunoId = state.profile!!.id
        assertEquals(app.getString(R.string.employee_added), runBlocking { viewModel.messages.first() })

        assertTrue(viewModel.setActiveEmployee(anaId).isSuccess)
        assertEquals(anaId, viewModel.uiState.value.profile?.id)

        assertTrue(viewModel.deleteEmployee(brunoId).isSuccess)
        state = viewModel.uiState.value
        assertEquals(1, state.employees.size)
        assertEquals(anaId, state.profile?.id)

        val lastGuard = viewModel.deleteEmployee(anaId)
        assertTrue(lastGuard.isFailure)
        assertEquals("Mantenha ao menos um funcionário cadastrado.", lastGuard.exceptionOrNull()?.message)
        assertEquals(1, viewModel.uiState.value.employees.size)
    }

    @Test
    fun employeeWithHistoryCannotBeRemoved() {
        saveMonthlyProfile()
        val viewModel = createViewModel()
        val anaId = viewModel.uiState.value.profile!!.id
        assertTrue(viewModel.addEmployee("Bruno", 50000L, 60000L, 2000L, 8, 0, WorkMode.MONTHLY, 0L).isSuccess)
        val brunoId = viewModel.uiState.value.profile!!.id
        assertTrue(viewModel.generateMonth(YearMonth.of(2027, 6)).isSuccess)
        assertTrue(viewModel.setActiveEmployee(anaId).isSuccess)

        val blocked = viewModel.deleteEmployee(brunoId)
        assertTrue(blocked.isFailure)
        assertEquals(
            "Funcionário possui histórico de pagamentos e não pode ser removido.",
            blocked.exceptionOrNull()?.message
        )
        assertEquals(2, viewModel.uiState.value.employees.size)
    }

    @Test
    fun updateCheckDiscoversServerAndDownloadsUsingDiscoveredUrl() {
        saveMonthlyProfile()
        val discovery = FakeDiscovery()
        val updates = FakeUpdateOperations()
        val manifest = UpdateManifest(99L, "9.9.0", "app.apk", "a".repeat(64), 3L, "Notas")
        updates.checkHandler = { _, callback -> callback(Result.success(manifest)) }
        updates.downloadHandler = { _, _, _, _, callback ->
            val file = java.io.File(app.cacheDir, "verified-update.apk").apply { writeText("apk") }
            callback(Result.success(file))
        }
        val viewModel = createViewModel(discovery = discovery, updates = updates)
        assertEquals(app.getString(R.string.update_status_initial), viewModel.uiState.value.update.statusText)

        viewModel.checkForUpdate()
        val checked = awaitUpdateState(viewModel) { !it.busy && it.installVisible }
        assertEquals(
            app.getString(R.string.update_version_available, "9.9.0", "\nNotas"),
            checked.statusText
        )
        assertEquals(listOf("http://192.168.0.10:8080"), updates.checkedUrls)
        assertEquals(1, discovery.findAllCalls)
        assertEquals("http://192.168.0.10:8080", KnownServerCache(app).getUrl())
        assertEquals("server-1", KnownServerCache(app).getServerId())

        viewModel.installUpdate()
        assertEquals(listOf("http://192.168.0.10:8080"), updates.downloadedUrls)
        assertEquals(99L, updates.downloadedManifest?.versionCode)
        assertEquals(app.getString(R.string.update_downloaded), viewModel.uiState.value.update.statusText)
    }

    @Test
    fun updateCheckUsesRememberedUrlWithoutDiscovery() {
        saveMonthlyProfile()
        val remembered = "http://192.168.0.50:8080"
        val cache = KnownServerCache(app)
        cache.save(remembered, "server-1")
        val discovery = FakeDiscovery()
        val updates = FakeUpdateOperations()
        val manifest = UpdateManifest(99L, "9.9.0", "app.apk", "a".repeat(64))
        updates.checkHandler = { url, callback ->
            assertEquals(remembered, url)
            callback(Result.success(manifest))
        }
        updates.downloadHandler = { _, _, _, _, callback ->
            callback(Result.success(java.io.File(app.cacheDir, "verified-update.apk").apply { writeText("apk") }))
        }
        val viewModel = createViewModel(discovery = discovery, updates = updates, cache = cache)
        viewModel.checkForUpdate()
        val state = awaitUpdateState(viewModel) { !it.busy && it.installVisible }
        assertTrue(state.statusText.contains("9.9.0"))
        assertEquals(listOf(remembered), updates.checkedUrls)
        assertEquals(0, discovery.findAllCalls)
        assertEquals(remembered, cache.getUrl())

        viewModel.installUpdate()
        assertEquals(listOf(remembered), updates.downloadedUrls)
    }

    @Test
    fun updateCheckRediscoversSavesAndRetriesWhenRememberedUrlIsUnreachable() {
        saveMonthlyProfile()
        val remembered = "http://192.168.0.50:8080"
        val cache = KnownServerCache(app)
        cache.save(remembered, "old-server")
        val discovery = FakeDiscovery()
        val updates = FakeUpdateOperations()
        val manifest = UpdateManifest(99L, "9.9.0", "app.apk", "a".repeat(64))
        updates.checkHandler = { url, callback ->
            if (url == remembered) {
                callback(Result.failure(java.io.IOException("timeout")))
            } else {
                callback(Result.success(manifest))
            }
        }
        val viewModel = createViewModel(discovery = discovery, updates = updates, cache = cache)
        viewModel.checkForUpdate()
        val state = awaitUpdateState(viewModel) { !it.busy && it.installVisible }
        assertTrue(state.statusText.contains("9.9.0"))
        assertEquals(listOf(remembered, "http://192.168.0.10:8080"), updates.checkedUrls)
        assertEquals(1, discovery.findAllCalls)
        assertEquals("http://192.168.0.10:8080", cache.getUrl())
        assertEquals("server-1", cache.getServerId())
    }

    @Test
    fun updateCheckRediscoversWhenRememberedUrlReturnsInvalidMetadata() {
        saveMonthlyProfile()
        val remembered = "http://192.168.0.50:8080"
        val cache = KnownServerCache(app)
        cache.save(remembered, "old-server")
        val discovery = FakeDiscovery()
        val updates = FakeUpdateOperations()
        val manifest = UpdateManifest(99L, "9.9.0", "app.apk", "a".repeat(64))
        updates.checkHandler = { url, callback ->
            if (url == remembered) {
                callback(Result.failure(IllegalArgumentException("Metadados inválidos")))
            } else {
                callback(Result.success(manifest))
            }
        }
        val viewModel = createViewModel(discovery = discovery, updates = updates, cache = cache)
        viewModel.checkForUpdate()
        val state = awaitUpdateState(viewModel) { !it.busy && it.installVisible }
        assertTrue(state.statusText.contains("9.9.0"))
        assertEquals(listOf(remembered, "http://192.168.0.10:8080"), updates.checkedUrls)
        assertEquals(1, discovery.findAllCalls)
        assertEquals("http://192.168.0.10:8080", cache.getUrl())
    }

    @Test
    fun updateCheckReportsNotFoundWhenRememberedUrlFailsAndDiscoveryFindsNothing() {
        saveMonthlyProfile()
        val remembered = "http://192.168.0.50:8080"
        val cache = KnownServerCache(app)
        cache.save(remembered, "old-server")
        val discovery = FakeDiscovery(servers = emptyList())
        val updates = FakeUpdateOperations()
        updates.checkHandler = { _, callback -> callback(Result.failure(java.io.IOException("timeout"))) }
        val viewModel = createViewModel(discovery = discovery, updates = updates, cache = cache)
        viewModel.checkForUpdate()
        val state = awaitUpdateState(viewModel) { !it.busy }
        assertEquals(app.getString(R.string.update_server_not_found), state.statusText)
        assertEquals(listOf(remembered), updates.checkedUrls)
        assertEquals(1, discovery.findAllCalls)
    }

    @Test
    fun updateCheckReportsUpToDateFromDiscoveredServer() {
        saveMonthlyProfile()
        val discovery = FakeDiscovery()
        val updates = FakeUpdateOperations()
        updates.checkHandler = { _, callback ->
            callback(Result.success(UpdateManifest(1L, "1.0", "app.apk", "b".repeat(64))))
        }
        val viewModel = createViewModel(discovery = discovery, updates = updates)
        viewModel.checkForUpdate()
        val state = awaitUpdateState(viewModel) { !it.busy }
        assertEquals(
            app.getString(R.string.update_up_to_date, br.com.salarycontroller.updates.AppVersion.versionName(app)),
            state.statusText
        )
        assertFalse(state.installVisible)
        assertEquals(listOf("http://192.168.0.10:8080"), updates.checkedUrls)
    }

    @Test
    fun updateCheckReportsWhenNoServerIsFound() {
        saveMonthlyProfile()
        val discovery = FakeDiscovery(servers = emptyList())
        val updates = FakeUpdateOperations()
        val viewModel = createViewModel(discovery = discovery, updates = updates)
        viewModel.checkForUpdate()
        val state = awaitUpdateState(viewModel) { !it.busy }
        assertEquals(app.getString(R.string.update_server_not_found), state.statusText)
        assertFalse(state.installVisible)
        assertEquals(1, discovery.findAllCalls)
        assertTrue(updates.checkedUrls.isEmpty())
    }

    @Test
    fun updateCheckWithoutWifiDoesNotSearchOrContactAnything() {
        saveMonthlyProfile()
        val cache = KnownServerCache(app)
        cache.save("http://192.168.0.50:8080", "server-1")
        val discovery = FakeDiscovery(onWifi = false)
        val updates = FakeUpdateOperations()
        val viewModel = createViewModel(discovery = discovery, updates = updates, cache = cache)
        viewModel.checkForUpdate()
        val state = viewModel.uiState.value.update
        assertEquals(app.getString(R.string.update_wifi_required), state.statusText)
        assertFalse(state.busy)
        assertEquals(0, discovery.findAllCalls)
        assertTrue(updates.checkedUrls.isEmpty())
    }

    @Test
    fun cachedServerSurvivesNewViewModelAndRediscoversAfterRememberedUrlStopsServing() {
        saveMonthlyProfile()
        val discoveredUrl = "http://192.168.0.10:8080"
        val newUrl = "http://192.168.0.30:8080"
        val manifest = UpdateManifest(99L, "9.9.0", "app.apk", "a".repeat(64))
        val cache = KnownServerCache(app)

        val discovery1 = FakeDiscovery()
        val updates1 = FakeUpdateOperations()
        updates1.checkHandler = { url, callback ->
            if (url == discoveredUrl) callback(Result.success(manifest))
            else callback(Result.failure(java.io.IOException("unexpected $url")))
        }
        val vm1 = createViewModel(discovery = discovery1, updates = updates1, cache = cache)
        vm1.checkForUpdate()
        awaitUpdateState(vm1) { !it.busy && it.installVisible }
        assertEquals(1, discovery1.findAllCalls)
        assertEquals(discoveredUrl, cache.getUrl())
        assertEquals("server-1", cache.getServerId())

        val discoveryThatMustNotRun = object : ServerDiscovery {
            override fun isOnWifi(): Boolean = true
            override fun findAll(): List<DiscoveredServer> =
                throw AssertionError("subnet discovery must not run while remembered URL works")
            override fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer? = null
            override fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer? = null
        }
        val updates2 = FakeUpdateOperations()
        updates2.checkHandler = { url, callback ->
            if (url == discoveredUrl) callback(Result.success(manifest))
            else callback(Result.failure(java.io.IOException("unexpected $url")))
        }
        val vm2 = createViewModel(discovery = discoveryThatMustNotRun, updates = updates2, cache = cache)
        vm2.checkForUpdate()
        awaitUpdateState(vm2) { !it.busy && it.installVisible }
        assertEquals(listOf(discoveredUrl), updates2.checkedUrls)

        val discovery3 = FakeDiscovery(servers = listOf(DiscoveredServer(newUrl, "server-2")))
        val updates3 = FakeUpdateOperations()
        updates3.checkHandler = { url, callback ->
            if (url == discoveredUrl) callback(Result.failure(java.io.IOException("connection refused")))
            else callback(Result.success(manifest))
        }
        val vm3 = createViewModel(discovery = discovery3, updates = updates3, cache = cache)
        vm3.checkForUpdate()
        awaitUpdateState(vm3) { !it.busy && it.installVisible }
        assertEquals(listOf(discoveredUrl, newUrl), updates3.checkedUrls)
        assertEquals(1, discovery3.findAllCalls)
        assertEquals(newUrl, cache.getUrl())
        assertEquals("server-2", cache.getServerId())
    }

    private class FakeDiscovery(
        var onWifi: Boolean = true,
        var servers: List<DiscoveredServer> = listOf(
            DiscoveredServer("http://192.168.0.10:8080", "server-1")
        )
    ) : ServerDiscovery {
        var findAllCalls = 0

        override fun isOnWifi(): Boolean = onWifi

        override fun findAll(): List<DiscoveredServer> {
            findAllCalls++
            return if (onWifi) servers else emptyList()
        }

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

    private class FakeUpdateOperations : UpdateOperations {
        var checkHandler: (String, (Result<UpdateManifest>) -> Unit) -> Unit = { _, callback ->
            callback(Result.failure(IllegalStateException("not configured")))
        }
        var downloadHandler: (
            String,
            UpdateManifest,
            Long,
            (Long, Long?) -> Unit,
            (Result<java.io.File>) -> Unit
        ) -> Unit = { _, _, _, _, callback ->
            callback(Result.failure(IllegalStateException("not configured")))
        }
        val checkedUrls = ArrayList<String>()
        val downloadedUrls = ArrayList<String>()
        var downloadedManifest: UpdateManifest? = null

        override fun checkForUpdate(baseUrl: String, callback: (Result<UpdateManifest>) -> Unit) {
            checkedUrls.add(baseUrl)
            checkHandler(baseUrl, callback)
        }

        override fun downloadUpdate(
            baseUrl: String,
            manifest: UpdateManifest,
            currentVersionCode: Long,
            onProgress: (Long, Long?) -> Unit,
            callback: (Result<java.io.File>) -> Unit
        ) {
            downloadedUrls.add(baseUrl)
            downloadedManifest = manifest
            downloadHandler(baseUrl, manifest, currentVersionCode, onProgress, callback)
        }
    }
}
