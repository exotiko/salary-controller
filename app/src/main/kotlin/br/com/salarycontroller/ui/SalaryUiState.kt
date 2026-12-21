package br.com.salarycontroller.ui

import br.com.salarycontroller.data.DailyWorkDay
import br.com.salarycontroller.data.Installment
import br.com.salarycontroller.data.SalaryProfile
import br.com.salarycontroller.receipts.ReceiptStore
import java.time.YearMonth

data class UpdateUiState(
    val statusText: String = "",
    val busy: Boolean = false,
    val installVisible: Boolean = false
)

data class SyncConflictItem(
    val seq: Long,
    val entityType: String,
    val entityId: String,
    val operation: String,
    val kind: String,
    val message: String,
    val baseRevision: Long,
    val serverRevision: Long,
    val serverDeleted: Boolean,
    val conflictingFields: List<String>,
    val localPayloadJson: String,
    val serverRowJson: String?
)

data class SyncUiState(
    val pairingCodeInput: String = "",
    val paired: Boolean = false,
    val pairedServerId: String? = null,
    val trustedWifiSummary: String = "",
    val statusText: String = "",
    val busy: Boolean = false,
    val pendingCount: Int = 0,
    val conflictCount: Int = 0,
    val lastSyncAt: String? = null,
    val needsWifiPermission: Boolean = false,
    val locationEnabled: Boolean = true,
    val pendingPairingMode: String? = null,
    val pairPromptVisible: Boolean = false,
    val conflicts: List<SyncConflictItem> = emptyList(),
    val sharedPairingCode: String? = null,
    val sharedPairingCodeExpiresAtMillis: Long? = null,
    val sharedPairingCodeValidMinutes: Int? = null
)

data class SalaryUiState(
    val fatalError: String? = null,
    val profile: SalaryProfile? = null,
    val employees: List<SalaryProfile> = emptyList(),
    val installments: List<Installment> = emptyList(),
    val dailyDays: List<DailyWorkDay> = emptyList(),
    val selectedMonth: YearMonth = initialCalendarMonth(),
    val expandedInstallmentIds: Set<String> = emptySet(),
    val expandedDailyDayIds: Set<String> = emptySet(),
    val installmentReceipts: Map<String, List<ReceiptStore.Receipt>> = emptyMap(),
    val dailyPaymentReceipts: Map<String, List<ReceiptStore.Receipt>> = emptyMap(),
    val update: UpdateUiState = UpdateUiState(),
    val sync: SyncUiState = SyncUiState()
)

data class AbsenceSelection(
    val businessDays: List<java.time.LocalDate>,
    val selectedDates: Set<String>
)
