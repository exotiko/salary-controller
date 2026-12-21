package br.com.salarycontroller.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import br.com.salarycontroller.R
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.DailyWorkDay
import br.com.salarycontroller.data.Installment
import br.com.salarycontroller.data.SalaryProfile
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.data.WorkMode
import androidx.lifecycle.viewModelScope
import br.com.salarycontroller.notifications.ReminderScheduler
import br.com.salarycontroller.receipts.ReceiptStore
import br.com.salarycontroller.sync.SyncBackgroundScheduler
import br.com.salarycontroller.sync.SyncManager
import br.com.salarycontroller.sync.SyncSettings
import br.com.salarycontroller.sync.SyncTriggerManager
import br.com.salarycontroller.sync.TrustedWifiManager
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.LocalServerDiscovery
import br.com.salarycontroller.discovery.ServerDiscovery
import br.com.salarycontroller.updates.AppVersion
import br.com.salarycontroller.updates.UpdateInstallAction
import br.com.salarycontroller.updates.UpdateInstaller
import br.com.salarycontroller.updates.UpdateManager
import br.com.salarycontroller.updates.UpdateManifest
import br.com.salarycontroller.updates.UpdateOperations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.atomic.AtomicBoolean

class SalaryViewModel @JvmOverloads constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    discoveryOverride: ServerDiscovery? = null,
    updateOperationsOverride: UpdateOperations? = null,
    syncManagerOverride: SyncManager? = null,
    serverCacheOverride: KnownServerCache? = null
) : AndroidViewModel(application) {
    private val app: Application = application
    private val repository = SalaryRepository(app)
    private val receiptStore = ReceiptStore(app, repository)
    private val serverDiscovery: ServerDiscovery = discoveryOverride ?: LocalServerDiscovery(app)
    private val serverCache: KnownServerCache = serverCacheOverride ?: KnownServerCache(app)
    private val updateManager: UpdateOperations = updateOperationsOverride ?: UpdateManager(app)
    private val syncSettings = SyncSettings(app)
    private val trustedWifiManager = TrustedWifiManager(app)
    private val syncManager: SyncManager = syncManagerOverride
        ?: SyncManager(app, repository, syncSettings, serverDiscovery, serverCache)
    private var syncTriggerManager: SyncTriggerManager? = null
    private val syncBusy = AtomicBoolean(false)

    private val planner: InstallmentPlanner?
    private val startupError: String?

    init {
        var createdPlanner: InstallmentPlanner? = null
        var error: String? = null
        try {
            createdPlanner = InstallmentPlanner(CalendarEngine.load(app))
        } catch (e: Exception) {
            error = app.getString(R.string.fatal_calendar, e.message ?: app.getString(R.string.generic_error))
        }
        planner = createdPlanner
        startupError = error
    }

    private val _uiState = MutableStateFlow(
        if (startupError != null) {
            SalaryUiState(fatalError = startupError, update = initialUpdateState())
        } else {
            buildInitialState()
        }
    )
    val uiState: StateFlow<SalaryUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val _installerEvents = Channel<Intent>(Channel.BUFFERED)
    val installerEvents: Flow<Intent> = _installerEvents.receiveAsFlow()

    private var closed = false

    init {
        SyncBackgroundScheduler.ensurePeriodic(app)
        restartSyncTriggers()
    }

    // ----- State plumbing (task 2.4) -----

    private fun initialUpdateState(): UpdateUiState = UpdateUiState(
        statusText = app.getString(R.string.update_status_initial),
        busy = false,
        installVisible = false
    )

    private fun buildInitialState(): SalaryUiState {
        val profile = repository.getProfile()
        planner?.let { updateUnpaidFutureInstallments(profile, it) }
        val month = savedStateHandle.get<String>(KEY_SELECTED_MONTH)
            ?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
            ?: initialCalendarMonth()
        val expandedInstallments = savedStateHandle.get<ArrayList<String>>(KEY_EXPANDED_INSTALLMENTS)
            ?.toSet() ?: emptySet()
        val expandedDays = savedStateHandle.get<ArrayList<String>>(KEY_EXPANDED_DAILY_DAYS)
            ?.toSet() ?: emptySet()
        return buildState(
            profile, month, expandedInstallments, expandedDays, initialUpdateState(),
            initialSyncUiState()
        )
    }

    private fun buildState(
        profile: SalaryProfile,
        month: YearMonth,
        expandedInstallments: Set<String>,
        expandedDays: Set<String>,
        update: UpdateUiState,
        sync: SyncUiState
    ): SalaryUiState {
        val employees = repository.listEmployees()
        val installments = repository.listInstallments(profile.id)
        val dailyDays = repository.listDailyWorkDays(profile.id)
        val installmentReceipts = HashMap<String, List<ReceiptStore.Receipt>>()
        for (installment in installments) {
            val receipts = receiptStore.list(installment.id)
            if (receipts.isNotEmpty()) installmentReceipts[installment.id] = receipts
        }
        val dailyReceipts = HashMap<String, List<ReceiptStore.Receipt>>()
        for (paymentId in dailyDays.mapNotNull { it.paymentId }.distinct()) {
            val receipts = receiptStore.listForDailyPayment(paymentId)
            if (receipts.isNotEmpty()) dailyReceipts[paymentId] = receipts
        }
        return SalaryUiState(
            fatalError = null,
            profile = profile,
            employees = employees,
            installments = installments,
            dailyDays = dailyDays,
            selectedMonth = month,
            expandedInstallmentIds = expandedInstallments,
            expandedDailyDayIds = expandedDays,
            installmentReceipts = installmentReceipts,
            dailyPaymentReceipts = dailyReceipts,
            update = update,
            sync = sync
        )
    }

    private fun refresh(triggerBackgroundWork: Boolean = true) {
        if (startupError != null) return
        val current = _uiState.value
        val profile = repository.getProfile()
        _uiState.value = buildState(
            profile,
            current.selectedMonth,
            current.expandedInstallmentIds,
            current.expandedDailyDayIds,
            current.update,
            buildSyncUiState(current.sync)
        )
        if (triggerBackgroundWork) SyncBackgroundScheduler.scheduleOneShot(app)
    }

    fun selectMonth(month: YearMonth) {
        savedStateHandle[KEY_SELECTED_MONTH] = month.toString()
        _uiState.update { it.copy(selectedMonth = month) }
    }

    fun toggleInstallmentExpanded(installmentId: String) {
        val current = _uiState.value
        val updated = if (installmentId in current.expandedInstallmentIds) {
            current.expandedInstallmentIds - installmentId
        } else {
            current.expandedInstallmentIds + installmentId
        }
        savedStateHandle[KEY_EXPANDED_INSTALLMENTS] = ArrayList(updated)
        _uiState.update { it.copy(expandedInstallmentIds = updated) }
    }

    fun toggleDailyDayExpanded(dayId: String) {
        val current = _uiState.value
        val updated = if (dayId in current.expandedDailyDayIds) {
            current.expandedDailyDayIds - dayId
        } else {
            current.expandedDailyDayIds + dayId
        }
        savedStateHandle[KEY_EXPANDED_DAILY_DAYS] = ArrayList(updated)
        _uiState.update { it.copy(expandedDailyDayIds = updated) }
    }

    fun postMessage(text: String) {
        _messages.trySend(text)
    }

    private fun postMessage(resourceId: Int, vararg args: Any) {
        postMessage(app.getString(resourceId, *args))
    }

    // ----- Monthly actions (task 2.5) -----

    fun generateMonth(month: YearMonth): Result<Unit> = runCatching {
        val activePlanner = planner ?: throw IllegalStateException(app.getString(R.string.generic_error))
        val profile = repository.getProfile()
        if (month.year != CalendarEngine.COVERAGE_YEAR) {
            throw CalendarEngine.OutsideCalendarCoverageException(month.year)
        }
        val plans = activePlanner.planMonth(
            month.year, month.monthValue,
            profile.firstExpectedCents, profile.secondExpectedCents, profile.transportDailyCents,
            profile.id
        )
        repository.syncPlannedInstallments(plans)
        val scheduler = ReminderScheduler(app, repository)
        for (plan in plans) {
            val saved = repository.getInstallment(plan.id)
            if (saved != null && "UNPAID" == saved.status) {
                scheduler.scheduleInstallment(saved, profile.reminderHour, profile.reminderMinute)
            }
        }
        refresh()
        postMessage(R.string.month_generate_success, formatMonthYear(month))
    }

    fun recordInstallmentPayment(
        installmentId: String,
        actualCents: Long,
        receivedDate: LocalDate
    ): Result<Unit> = runCatching {
        repository.markReceived(installmentId, actualCents, receivedDate.toString())
        ReminderScheduler(app, repository).cancelInstallment(installmentId)
        refresh()
        postMessage(R.string.payment_recorded)
    }

    fun reopenInstallment(installmentId: String): Result<Unit> = runCatching {
        repository.markUnpaid(installmentId)
        reschedulePending(repository.getProfile())
        refresh()
        postMessage(R.string.payment_reopened)
    }

    fun absenceSelection(installmentId: String): Result<AbsenceSelection> = runCatching {
        val activePlanner = planner ?: throw IllegalStateException(app.getString(R.string.generic_error))
        val installment = repository.getInstallment(installmentId)
            ?: throw IllegalArgumentException("Installment not found: $installmentId")
        if ("UNPAID" != installment.status) throw IllegalStateException(app.getString(R.string.absence_not_unpaid))
        if (installment.transportWeekStart == null) {
            throw IllegalStateException(app.getString(R.string.absence_no_transport_period))
        }
        val businessDays = activePlanner.paymentPeriodBusinessDates(
            installment.year, installment.month, installment.sequence
        )
        AbsenceSelection(businessDays, repository.listAbsenceDates(installmentId).toSet())
    }

    fun saveAbsences(installmentId: String, selectedDates: Set<String>): Result<Unit> = runCatching {
        val activePlanner = planner ?: throw IllegalStateException(app.getString(R.string.generic_error))
        val installment = repository.getInstallment(installmentId)
            ?: throw IllegalArgumentException("Installment not found: $installmentId")
        if ("UNPAID" != installment.status) throw IllegalStateException(app.getString(R.string.absence_not_unpaid))
        val businessDays = activePlanner.paymentPeriodBusinessDates(
            installment.year, installment.month, installment.sequence
        )
        val existing = repository.listAbsenceDates(installmentId).toSet()
        for (day in businessDays) {
            val iso = day.toString()
            val had = iso in existing
            val wants = iso in selectedDates
            if (wants && !had) repository.addAbsence(installmentId, iso)
            if (!wants && had) repository.removeAbsence(installmentId, iso)
        }
        refresh()
        postMessage(R.string.absences_saved)
    }

    fun importInstallmentReceipt(installmentId: String, uri: Uri): Result<Unit> = runCatching {
        receiptStore.importReceipt(installmentId, uri)
        refresh()
        postMessage(R.string.receipt_saved)
    }

    fun removeReceipt(receipt: ReceiptStore.Receipt): Result<Unit> = runCatching {
        receiptStore.remove(receipt)
        refresh()
        postMessage(R.string.receipt_removed)
    }

    fun receiptContentUri(receipt: ReceiptStore.Receipt): Uri = receiptStore.contentUri(receipt)

    // ----- Daily actions (task 2.6) -----

    fun addDailyDay(workDate: LocalDate, status: String): Result<Unit> = runCatching {
        val profile = repository.getProfile()
        repository.addDailyWorkDay(
            profile.id, workDate.toString(), status, profile.dailyRateCents, profile.transportDailyCents
        )
        refresh()
        postMessage(R.string.daily_day_added)
    }

    fun rescheduleDailyDay(dayId: String, newDate: LocalDate): Result<Unit> = runCatching {
        repository.rescheduleDailyWorkDay(dayId, newDate.toString())
        refresh()
        postMessage(R.string.daily_rescheduled)
    }

    fun cancelDailyDay(dayId: String): Result<Unit> = runCatching {
        repository.cancelDailyWorkDay(dayId)
        refresh()
        postMessage(R.string.daily_cancelled)
    }

    fun markDailyDayWorked(dayId: String): Result<Unit> = runCatching {
        repository.markDailyWorkDayWorked(dayId)
        refresh()
        postMessage(R.string.daily_marked_worked)
    }

    fun recordDailyPayment(
        dayIds: List<String>,
        actualCents: Long,
        receivedDate: LocalDate
    ): Result<Unit> = runCatching {
        val employeeId = dayIds.firstOrNull()
            ?.let { repository.getDailyWorkDay(it)?.employeeId }
            ?: repository.getProfile().id
        repository.recordDailyPayment(employeeId, dayIds, actualCents, receivedDate.toString())
        refresh()
        postMessage(R.string.daily_payment_recorded)
    }

    fun reopenDailyPayment(paymentId: String): Result<Unit> = runCatching {
        for (receipt in receiptStore.listForDailyPayment(paymentId)) receiptStore.remove(receipt)
        repository.deleteDailyPayment(paymentId)
        refresh()
        postMessage(R.string.daily_reopened)
    }

    fun importDailyPaymentReceipt(paymentId: String, uri: Uri): Result<Unit> = runCatching {
        receiptStore.importDailyPaymentReceipt(paymentId, uri)
        refresh()
        postMessage(R.string.receipt_saved)
    }

    // ----- Employee, profile, and update actions (task 2.7) -----

    fun addEmployee(
        personName: String,
        firstCents: Long,
        secondCents: Long,
        transportDailyCents: Long,
        reminderHour: Int,
        reminderMinute: Int,
        workMode: String,
        dailyRateCents: Long
    ): Result<Unit> = runCatching {
        val newId = repository.addEmployee(
            personName, firstCents, secondCents, transportDailyCents,
            reminderHour, reminderMinute, workMode, dailyRateCents
        )
        repository.setActiveEmployee(newId)
        val updatedProfile = repository.getEmployee(newId)
            ?: throw IllegalStateException("Funcionário não encontrado.")
        applyProfileFollowUps(updatedProfile)
        refresh()
        postMessage(R.string.employee_added)
    }

    fun saveProfile(
        employeeId: String,
        personName: String,
        firstCents: Long,
        secondCents: Long,
        transportDailyCents: Long,
        reminderHour: Int,
        reminderMinute: Int,
        workMode: String,
        dailyRateCents: Long
    ): Result<Unit> = runCatching {
        repository.saveEmployeeProfile(
            employeeId, personName, firstCents, secondCents, transportDailyCents,
            reminderHour, reminderMinute, workMode, dailyRateCents
        )
        val updatedProfile = repository.getEmployee(employeeId)
            ?: throw IllegalStateException("Funcionário não encontrado.")
        applyProfileFollowUps(updatedProfile)
        refresh()
        postMessage(R.string.profile_saved)
    }

    private fun applyProfileFollowUps(updatedProfile: SalaryProfile) {
        if (WorkMode.MONTHLY == updatedProfile.workMode) {
            planner?.let { updateUnpaidFutureInstallments(updatedProfile, it) }
        } else {
            repository.updateOpenDailyWorkSnapshots(
                updatedProfile.id, updatedProfile.dailyRateCents, updatedProfile.transportDailyCents
            )
        }
        reschedulePending(updatedProfile)
    }

    fun setActiveEmployee(employeeId: String): Result<Unit> = runCatching {
        repository.setActiveEmployee(employeeId)
        val current = _uiState.value
        val newProfile = repository.getProfile()
        // Drop expanded IDs that belong to the previous employee's records.
        savedStateHandle[KEY_EXPANDED_INSTALLMENTS] = ArrayList<String>()
        savedStateHandle[KEY_EXPANDED_DAILY_DAYS] = ArrayList<String>()
        _uiState.value = buildState(
            newProfile, current.selectedMonth, emptySet(), emptySet(), current.update, current.sync
        )
    }

    fun deleteEmployee(employeeId: String): Result<Unit> = runCatching {
        repository.deleteEmployee(employeeId)
        savedStateHandle[KEY_EXPANDED_INSTALLMENTS] = ArrayList<String>()
        savedStateHandle[KEY_EXPANDED_DAILY_DAYS] = ArrayList<String>()
        val current = _uiState.value
        val newProfile = repository.getProfile()
        _uiState.value = buildState(
            newProfile, current.selectedMonth, emptySet(), emptySet(), current.update, current.sync
        )
        SyncBackgroundScheduler.scheduleOneShot(app)
        postMessage(R.string.employee_removed)
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        if (granted) {
            runCatching { reschedulePending(repository.getProfile()) }
            postMessage(R.string.ajustes_notifications_enabled)
        } else {
            postMessage(R.string.ajustes_notifications_denied)
        }
    }

    private var availableUpdateManifest: UpdateManifest? = null
    private var availableUpdateBaseUrl: String? = null

    fun checkForUpdate() {
        if (_uiState.value.update.busy) return
        availableUpdateManifest = null
        availableUpdateBaseUrl = null
        if (!serverDiscovery.isOnWifi()) {
            _uiState.update {
                it.copy(
                    update = it.update.copy(
                        busy = false,
                        installVisible = false,
                        statusText = app.getString(R.string.update_wifi_required)
                    )
                )
            }
            return
        }
        val rememberedUrl = serverCache.getUrl()
        if (rememberedUrl != null) {
            _uiState.update {
                it.copy(
                    update = it.update.copy(
                        busy = true,
                        installVisible = false,
                        statusText = app.getString(R.string.update_checking)
                    )
                )
            }
            updateManager.checkForUpdate(rememberedUrl) { result ->
                if (closed) return@checkForUpdate
                if (result.isSuccess) {
                    applyUpdateCheckResult(rememberedUrl, result)
                } else {
                    discoverAndCheckUpdate()
                }
            }
        } else {
            discoverAndCheckUpdate()
        }
    }

    private fun discoverAndCheckUpdate() {
        _uiState.update {
            it.copy(
                update = it.update.copy(
                    busy = true,
                    installVisible = false,
                    statusText = app.getString(R.string.update_discovering)
                )
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val server = runCatching { serverDiscovery.findFirst() }.getOrNull()
            if (closed) return@launch
            if (server == null) {
                _uiState.update {
                    it.copy(
                        update = it.update.copy(
                            busy = false,
                            installVisible = false,
                            statusText = app.getString(R.string.update_server_not_found)
                        )
                    )
                }
                return@launch
            }
            serverCache.save(server)
            _uiState.update {
                it.copy(update = it.update.copy(statusText = app.getString(R.string.update_checking)))
            }
            updateManager.checkForUpdate(server.baseUrl) { result ->
                if (!closed) applyUpdateCheckResult(server.baseUrl, result)
            }
        }
    }

    private fun applyUpdateCheckResult(baseUrl: String, result: Result<UpdateManifest>) {
        result.fold(
            onSuccess = { manifest ->
                if (manifest.isNewerThan(AppVersion.versionCode(app))) {
                    availableUpdateManifest = manifest
                    availableUpdateBaseUrl = baseUrl
                    val notes = manifest.notes?.let { "\n$it" } ?: ""
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                busy = false,
                                installVisible = true,
                                statusText = app.getString(
                                    R.string.update_version_available, manifest.versionName, notes
                                )
                            )
                        )
                    }
                } else {
                    availableUpdateManifest = null
                    availableUpdateBaseUrl = null
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                busy = false,
                                installVisible = false,
                                statusText = app.getString(
                                    R.string.update_up_to_date, AppVersion.versionName(app)
                                )
                            )
                        )
                    }
                }
            },
            onFailure = { error ->
                availableUpdateManifest = null
                availableUpdateBaseUrl = null
                _uiState.update {
                    it.copy(
                        update = it.update.copy(
                            busy = false,
                            installVisible = false,
                            statusText = app.getString(
                                R.string.update_check_failed,
                                error.message ?: app.getString(R.string.update_network_failure)
                            )
                        )
                    )
                }
            }
        )
    }

    fun installUpdate() {
        if (_uiState.value.update.busy) return
        val manifest = availableUpdateManifest
        val baseUrl = availableUpdateBaseUrl
        if (manifest == null || baseUrl == null) {
            _uiState.update {
                it.copy(update = it.update.copy(statusText = app.getString(R.string.update_no_manifest)))
            }
            return
        }
        _uiState.update {
            it.copy(
                update = it.update.copy(
                    busy = true,
                    statusText = app.getString(R.string.update_downloading)
                )
            )
        }
        updateManager.downloadUpdate(
            baseUrl,
            manifest,
            AppVersion.versionCode(app),
            { downloaded, total ->
                if (!closed) {
                    val text = if (total != null && total > 0) {
                        val percent = ((downloaded * 100) / total).coerceIn(0, 100)
                        app.getString(R.string.update_downloading_percent, percent)
                    } else {
                        app.getString(R.string.update_downloading_progress)
                    }
                    _uiState.update { it.copy(update = it.update.copy(statusText = text)) }
                }
            }
        ) { result ->
            if (closed) return@downloadUpdate
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                busy = false,
                                statusText = app.getString(R.string.update_downloaded)
                            )
                        )
                    }
                    launchVerifiedUpdateInstaller()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                busy = false,
                                statusText = app.getString(
                                    R.string.update_failed,
                                    error.message ?: app.getString(R.string.update_download_invalid)
                                )
                            )
                        )
                    }
                }
            )
        }
    }

    private fun launchVerifiedUpdateInstaller() {
        when (val action = UpdateInstaller.resolveInstallAction(app)) {
            is UpdateInstallAction.RequestInstallPermission -> {
                postMessage(R.string.update_install_permission)
                _installerEvents.trySend(action.intent)
            }
            is UpdateInstallAction.OpenInstaller -> _installerEvents.trySend(action.intent)
        }
    }

    // ----- Domain follow-ups shared by actions (tasks 2.5-2.7) -----

    private fun updateUnpaidFutureInstallments(profile: SalaryProfile, planner: InstallmentPlanner) {
        if (WorkMode.MONTHLY != profile.workMode) return
        val today = manausToday()
        for (installment in repository.listUnpaidInstallments(profile.id)) {
            val dueDate = LocalDate.parse(installment.dueDate)
            if (dueDate.isBefore(today) || installment.year != CalendarEngine.COVERAGE_YEAR) continue
            repository.syncPlannedInstallments(
                planner.planMonth(
                    installment.year, installment.month,
                    profile.firstExpectedCents, profile.secondExpectedCents, profile.transportDailyCents,
                    profile.id
                ),
                today
            )
        }
    }

    private fun reschedulePending(profile: SalaryProfile) {
        val scheduler = ReminderScheduler(app, repository)
        for (installment in repository.listUnpaidInstallments(profile.id)) {
            if (WorkMode.MONTHLY == profile.workMode) {
                scheduler.scheduleInstallment(installment, profile.reminderHour, profile.reminderMinute)
            } else {
                scheduler.cancelInstallment(installment.id)
            }
        }
    }

    // ----- Sync (device-sync capability) -----

    private fun initialSyncUiState(): SyncUiState {
        val base = SyncUiState(
            paired = syncSettings.isPaired(),
            pairedServerId = syncSettings.getPinnedServerId(),
            trustedWifiSummary = syncSettings.trustedWifiSummary(),
            needsWifiPermission = trustedWifiManager.missingPermissions().isNotEmpty(),
            locationEnabled = trustedWifiManager.isLocationEnabled()
        )
        return buildSyncUiState(base)
    }

    private fun buildSyncUiState(previous: SyncUiState): SyncUiState {
        val paired = syncSettings.isPaired()
        val conflicts = loadConflictItems()
        val pending = repository.countPendingOps()
        val status = if (previous.busy) {
            previous.statusText
        } else {
            computeSyncStatus(paired, pending, conflicts.size)
        }
        return previous.copy(
            paired = paired,
            pairedServerId = syncSettings.getPinnedServerId(),
            trustedWifiSummary = syncSettings.trustedWifiSummary(),
            pendingCount = pending,
            conflictCount = conflicts.size,
            conflicts = conflicts,
            lastSyncAt = syncSettings.getLastSyncAt(),
            needsWifiPermission = trustedWifiManager.missingPermissions().isNotEmpty(),
            locationEnabled = trustedWifiManager.isLocationEnabled(),
            statusText = status,
            sharedPairingCode = if (paired) previous.sharedPairingCode else null,
            sharedPairingCodeExpiresAtMillis = if (paired) previous.sharedPairingCodeExpiresAtMillis else null,
            sharedPairingCodeValidMinutes = if (paired) previous.sharedPairingCodeValidMinutes else null
        )
    }

    private fun computeSyncStatus(paired: Boolean, pending: Int, conflicts: Int): String {
        if (!paired) return app.getString(R.string.sync_unpaired_status)
        val lastError = syncSettings.getLastSyncError()
        if (lastError != null) return app.getString(R.string.sync_status_error, lastError)
        if (conflicts > 0) return app.getString(R.string.sync_status_conflicts, conflicts)
        if (pending > 0) return app.getString(R.string.sync_status_pending, pending)
        val last = syncSettings.getLastSyncAt()
        if (last != null) return app.getString(R.string.sync_status_synced, last)
        return app.getString(R.string.sync_status_ready)
    }

    private fun loadConflictItems(): List<SyncConflictItem> =
        repository.listConflicts().map { op ->
            val info = repository.parseConflict(op)
            SyncConflictItem(
                seq = op.seq,
                entityType = op.entityType,
                entityId = op.entityId,
                operation = op.operation,
                kind = info?.kind ?: "overlap",
                message = info?.message ?: "",
                baseRevision = op.baseRevision,
                serverRevision = info?.serverRevision ?: 0,
                serverDeleted = info?.serverDeleted ?: false,
                conflictingFields = info?.conflictingFields ?: emptyList(),
                localPayloadJson = op.payload.toString(),
                serverRowJson = info?.serverRow?.toString()
            )
        }

    private fun restartSyncTriggers() {
        syncTriggerManager?.close()
        syncTriggerManager = SyncTriggerManager(app, syncSettings, trustedWifiManager) {
            requestSyncInternal(silent = true, onlyIfIdle = true)
        }.also { if (syncSettings.isPaired()) it.start() }
    }

    fun syncPairingCodeInputChanged(value: String) {
        _uiState.update { it.copy(sync = it.sync.copy(pairingCodeInput = value)) }
    }

    fun pairWithServer() {
        if (!syncBusy.compareAndSet(false, true)) return
        val code = _uiState.value.sync.pairingCodeInput
        if (code.isBlank()) {
            syncBusy.set(false)
            postMessage(R.string.sync_pairing_code_required)
            return
        }
        _uiState.update {
            it.copy(sync = it.sync.copy(busy = true, statusText = app.getString(R.string.sync_discovering_server)))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val response = syncManager.pair(code, syncSettings.getDeviceLabel())
                captureWifiSilently()
                syncBusy.set(false)
                handlePairingResponse(response.initialized)
            } catch (e: Exception) {
                syncBusy.set(false)
                _uiState.update {
                    it.copy(
                        sync = it.sync.copy(
                            busy = false,
                            statusText = app.getString(R.string.sync_pairing_failed, e.message ?: app.getString(R.string.generic_error))
                        )
                    )
                }
                postMessage(app.getString(R.string.sync_pairing_failed, e.message ?: app.getString(R.string.generic_error)))
            }
        }
    }

    internal fun handlePairingResponse(serverInitialized: Boolean) {
        _uiState.update {
            it.copy(
                sync = it.sync.copy(
                    paired = true,
                    pairedServerId = syncSettings.getPinnedServerId(),
                    busy = false,
                    pairingCodeInput = "",
                    sharedPairingCode = null,
                    sharedPairingCodeExpiresAtMillis = null,
                    sharedPairingCodeValidMinutes = null,
                    pendingPairingMode = if (serverInitialized) PAIR_MODE_JOIN else PAIR_MODE_REFERENCE,
                    pairPromptVisible = true,
                    trustedWifiSummary = syncSettings.trustedWifiSummary(),
                    statusText = if (serverInitialized) {
                        app.getString(R.string.sync_join_prompt_title)
                    } else {
                        app.getString(R.string.sync_reference_prompt_title)
                    }
                )
            )
        }
    }

    fun cancelPairPrompt() {
        syncManager.cancelPairing()
        _uiState.update {
            it.copy(
                sync = it.sync.copy(
                    paired = false,
                    pairedServerId = null,
                    pairPromptVisible = false,
                    pendingPairingMode = null,
                    busy = false,
                    sharedPairingCode = null,
                    sharedPairingCodeExpiresAtMillis = null,
                    sharedPairingCodeValidMinutes = null,
                    statusText = app.getString(R.string.sync_unpaired_status)
                )
            )
        }
    }

    fun confirmPairPrompt() {
        val mode = _uiState.value.sync.pendingPairingMode ?: return
        if (!syncBusy.compareAndSet(false, true)) return
        _uiState.update {
            it.copy(
                sync = it.sync.copy(
                    busy = true,
                    statusText = if (mode == PAIR_MODE_JOIN) app.getString(R.string.sync_join_downloading)
                    else app.getString(R.string.sync_reference_uploading)
                )
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (mode == PAIR_MODE_JOIN) syncManager.joinFromServer() else syncManager.bootstrapAsReference()
                syncBusy.set(false)
                _uiState.update {
                    it.copy(
                        sync = it.sync.copy(
                            pairPromptVisible = false,
                            pendingPairingMode = null,
                            busy = false,
                            statusText = ""
                        )
                    )
                }
                restartSyncTriggers()
                refresh(false)
                postMessage(
                    if (mode == PAIR_MODE_JOIN) R.string.sync_joined_success else R.string.sync_reference_uploaded
                )
            } catch (e: Exception) {
                syncBusy.set(false)
                val message = e.message ?: app.getString(R.string.generic_error)
                val failure = if (mode == PAIR_MODE_JOIN) {
                    app.getString(R.string.sync_join_failed, message)
                } else {
                    app.getString(R.string.sync_bootstrap_failed, message)
                }
                _uiState.update {
                    it.copy(sync = it.sync.copy(busy = false, statusText = failure))
                }
                postMessage(failure)
            }
        }
    }

    fun forgetServer() {
        syncBusy.set(false)
        syncManager.forgetServer()
        restartSyncTriggers()
        _uiState.update {
            it.copy(
                sync = it.sync.copy(
                    paired = false,
                    pairedServerId = null,
                    pairingCodeInput = "",
                    pairPromptVisible = false,
                    pendingPairingMode = null,
                    busy = false,
                    sharedPairingCode = null,
                    sharedPairingCodeExpiresAtMillis = null,
                    sharedPairingCodeValidMinutes = null,
                    statusText = app.getString(R.string.sync_unpaired_status)
                )
            )
        }
        refresh(false)
        postMessage(R.string.sync_forgotten)
    }

    fun showPairingCodeForNewDevice() {
        if (!_uiState.value.sync.paired) {
            postMessage(R.string.sync_not_paired)
            return
        }
        if (!syncBusy.compareAndSet(false, true)) return
        _uiState.update {
            it.copy(
                sync = it.sync.copy(
                    busy = true,
                    sharedPairingCode = null,
                    sharedPairingCodeExpiresAtMillis = null,
                    sharedPairingCodeValidMinutes = null,
                    statusText = app.getString(R.string.sync_pairing_code_requesting)
                )
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val response = syncManager.requestPairingCode()
                syncBusy.set(false)
                val expiresAt = System.currentTimeMillis() +
                    response.expiresInSeconds.coerceAtLeast(0) * 1000L
                val minutes = maxOf(1, (response.expiresInSeconds + 59) / 60)
                _uiState.update {
                    it.copy(
                        sync = it.sync.copy(
                            busy = false,
                            sharedPairingCode = response.code,
                            sharedPairingCodeExpiresAtMillis = expiresAt,
                            sharedPairingCodeValidMinutes = minutes,
                            statusText = app.getString(R.string.sync_pairing_code_shown)
                        )
                    )
                }
            } catch (e: Exception) {
                syncBusy.set(false)
                val failure = app.getString(
                    R.string.sync_pairing_code_failed,
                    e.message ?: app.getString(R.string.generic_error)
                )
                _uiState.update {
                    it.copy(sync = it.sync.copy(busy = false, statusText = failure))
                }
                postMessage(failure)
            }
        }
    }

    fun clearSharedPairingCode() {
        val sync = _uiState.value.sync
        if (sync.sharedPairingCode == null &&
            sync.sharedPairingCodeExpiresAtMillis == null &&
            sync.sharedPairingCodeValidMinutes == null
        ) return
        val shown = app.getString(R.string.sync_pairing_code_shown)
        val requesting = app.getString(R.string.sync_pairing_code_requesting)
        val freshStatus = if (sync.statusText == shown || sync.statusText == requesting) {
            computeSyncStatus(sync.paired, sync.pendingCount, sync.conflictCount)
        } else {
            sync.statusText
        }
        _uiState.update {
            it.copy(
                sync = it.sync.copy(
                    sharedPairingCode = null,
                    sharedPairingCodeExpiresAtMillis = null,
                    sharedPairingCodeValidMinutes = null,
                    statusText = freshStatus
                )
            )
        }
    }

    fun expireSharedPairingCode() {
        val sync = _uiState.value.sync
        val expiresAt = sync.sharedPairingCodeExpiresAtMillis ?: return
        if (sync.sharedPairingCode != null && System.currentTimeMillis() >= expiresAt) {
            clearSharedPairingCode()
        }
    }

    fun syncNow() {
        requestSyncInternal(silent = false, onlyIfIdle = false)
    }

    private fun requestSyncInternal(silent: Boolean, onlyIfIdle: Boolean) {
        if (!syncSettings.isPaired()) {
            if (!silent) postMessage(R.string.sync_not_paired)
            return
        }
        if (!syncBusy.compareAndSet(false, true)) {
            if (!onlyIfIdle) return
            return
        }
        _uiState.update {
            it.copy(sync = it.sync.copy(busy = true, statusText = app.getString(R.string.sync_status_syncing)))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val summary = syncManager.syncNow()
                syncBusy.set(false)
                _uiState.update { it.copy(sync = it.sync.copy(busy = false)) }
                refresh(false)
                if (!silent) {
                    postMessage(
                        app.getString(
                            R.string.sync_summary_message,
                            summary.pushed, summary.conflicts, summary.pending
                        )
                    )
                }
            } catch (e: Exception) {
                syncBusy.set(false)
                _uiState.update { it.copy(sync = it.sync.copy(busy = false)) }
                refresh(false)
                if (!silent) {
                    postMessage(app.getString(R.string.sync_failed, e.message ?: app.getString(R.string.generic_error)))
                }
            }
        }
    }

    fun addCurrentWifi() {
        try {
            trustedWifiManager.captureCurrentWifi(syncSettings)
            _uiState.update {
                it.copy(
                    sync = it.sync.copy(
                        trustedWifiSummary = syncSettings.trustedWifiSummary(),
                        needsWifiPermission = trustedWifiManager.missingPermissions().isNotEmpty(),
                        locationEnabled = trustedWifiManager.isLocationEnabled(),
                        statusText = app.getString(R.string.sync_wifi_added)
                    )
                )
            }
            postMessage(R.string.sync_wifi_added)
        } catch (e: Exception) {
            val message = e.message ?: app.getString(R.string.sync_wifi_add_failed)
            _uiState.update { it.copy(sync = it.sync.copy(statusText = message)) }
            postMessage(message)
        }
    }

    fun onWifiPermissionResult(granted: Boolean) {
        if (granted) {
            addCurrentWifi()
        } else {
            _uiState.update {
                it.copy(
                    sync = it.sync.copy(
                        needsWifiPermission = true,
                        statusText = app.getString(R.string.sync_wifi_permission_denied)
                    )
                )
            }
            postMessage(R.string.sync_wifi_permission_denied)
        }
    }

    private fun captureWifiSilently() {
        try {
            if (trustedWifiManager.isWifiConnected() && trustedWifiManager.hasRequiredPermission() &&
                trustedWifiManager.isLocationEnabled()
            ) {
                trustedWifiManager.captureCurrentWifi(syncSettings)
            }
        } catch (ignored: Exception) {
        }
    }

    fun resolveConflict(item: SyncConflictItem, keepLocal: Boolean) {
        val op = repository.listPendingOps().firstOrNull { it.seq == item.seq }
        if (op == null) {
            refresh(false)
            return
        }
        try {
            if (keepLocal) {
                syncManager.resolveConflictKeepLocal(op)
                postMessage(R.string.sync_conflict_kept_local)
            } else {
                syncManager.resolveConflictKeepRemote(op)
                postMessage(R.string.sync_conflict_used_remote)
            }
            refresh(false)
            requestSyncInternal(silent = true, onlyIfIdle = true)
        } catch (e: Exception) {
            postMessage(e.message ?: app.getString(R.string.generic_error))
            refresh(false)
        }
    }

    override fun onCleared() {
        closed = true
        syncTriggerManager?.close()
        updateManager.close()
        repository.close()
        super.onCleared()
    }

    companion object {
        internal const val KEY_SELECTED_MONTH = "selected_month"
        internal const val KEY_EXPANDED_INSTALLMENTS = "expanded_installments"
        internal const val KEY_EXPANDED_DAILY_DAYS = "expanded_daily_days"
        internal const val PAIR_MODE_REFERENCE = "REFERENCE"
        internal const val PAIR_MODE_JOIN = "JOIN"
    }
}
