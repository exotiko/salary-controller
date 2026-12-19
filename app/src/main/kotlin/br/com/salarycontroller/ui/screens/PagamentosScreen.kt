package br.com.salarycontroller.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.salarycontroller.R
import br.com.salarycontroller.data.DailyWorkDay
import br.com.salarycontroller.data.Installment
import br.com.salarycontroller.data.SalaryProfile
import br.com.salarycontroller.data.WorkMode
import br.com.salarycontroller.receipts.ReceiptStore
import br.com.salarycontroller.ui.AbsenceSelection
import br.com.salarycontroller.ui.SalaryUiState
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.components.ConfirmDialog
import br.com.salarycontroller.ui.components.EmptyStateCard
import br.com.salarycontroller.ui.components.SectionHeader
import br.com.salarycontroller.ui.formatCents
import br.com.salarycontroller.ui.workModeLabel

private sealed interface ReceiptTarget {
    data class Installment(val id: String) : ReceiptTarget
    data class DailyPayment(val id: String) : ReceiptTarget
}

private data class AbsencesDialogState(
    val installment: Installment,
    val selection: AbsenceSelection
)

private const val INSTALLMENT_RECEIPT_PREFIX = "i:"
private const val DAILY_RECEIPT_PREFIX = "d:"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagamentosScreen(
    state: SalaryUiState,
    viewModel: SalaryViewModel,
    snackbarHostState: SnackbarHostState,
    onNavigateToEmployees: () -> Unit
) {
    val profile = state.profile ?: return
    val context = LocalContext.current
    var showEmployeeSwitcher by rememberSaveable { mutableStateOf(false) }
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }
    var paymentTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var absencesDialogState by remember { mutableStateOf<AbsencesDialogState?>(null) }
    var receiptsTargetKey by rememberSaveable { mutableStateOf<String?>(null) }
    var reopenInstallmentTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingReceiptTarget by remember { mutableStateOf<ReceiptTarget?>(null) }
    var showNewDaySheet by rememberSaveable { mutableStateOf(false) }
    var rescheduleDayId by rememberSaveable { mutableStateOf<String?>(null) }
    var cancelDayId by rememberSaveable { mutableStateOf<String?>(null) }
    var reopenDailyPaymentId by rememberSaveable { mutableStateOf<String?>(null) }
    var showPaymentSelection by rememberSaveable { mutableStateOf(false) }
    var dailyPaymentDayIds by remember { mutableStateOf<List<String>?>(null) }
    val unpaidWorkedDays = state.dailyDays.filter { it.status == DailyWorkDay.WORKED && !it.isPaid }
    val dailyFabLabel = stringResource(R.string.daily_fab)

    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = pendingReceiptTarget
        pendingReceiptTarget = null
        if (uri != null && target != null) {
            val result = when (target) {
                is ReceiptTarget.Installment -> viewModel.importInstallmentReceipt(target.id, uri)
                is ReceiptTarget.DailyPayment -> viewModel.importDailyPaymentReceipt(target.id, uri)
            }
            result.onFailure { error ->
                viewModel.postMessage(
                    context.getString(
                        R.string.receipt_save_failed,
                        error.message ?: context.getString(R.string.receipt_pick_error_fallback)
                    )
                )
            }
        }
    }

    fun launchReceiptPicker(target: ReceiptTarget) {
        pendingReceiptTarget = target
        receiptPicker.launch(arrayOf("image/*", "application/pdf"))
    }

    fun openReceipt(receipt: ReceiptStore.Receipt) {
        try {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(viewModel.receiptContentUri(receipt), receipt.mimeType)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            viewModel.postMessage(context.getString(R.string.receipt_open_unavailable))
        } catch (e: Exception) {
            viewModel.postMessage(context.getString(R.string.receipt_open_unavailable))
        }
    }

    fun showFailure(error: Throwable?) {
        viewModel.postMessage(error?.message ?: context.getString(R.string.generic_error))
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_title)) }) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (WorkMode.DAILY == profile.workMode) {
                ExtendedFloatingActionButton(
                    onClick = { showNewDaySheet = true },
                    modifier = Modifier.semantics { contentDescription = dailyFabLabel },
                    icon = { Icon(imageVector = Icons.Filled.Add, contentDescription = null) },
                    text = { Text(dailyFabLabel) }
                )
            }
        }
    ) { padding ->
        AnimatedContent(
            targetState = WorkMode.DAILY == profile.workMode,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            label = "pagamentos_mode"
        ) { isDaily ->
            if (isDaily) {
                DailyPagamentosList(
                    state = state,
                    profile = profile,
                    unpaidWorkedDays = unpaidWorkedDays,
                    viewModel = viewModel,
                    onShowEmployees = { showEmployeeSwitcher = true },
                    onPayPending = {
                        if (unpaidWorkedDays.isEmpty()) {
                            viewModel.postMessage(context.getString(R.string.daily_no_pending))
                        } else {
                            showPaymentSelection = true
                        }
                    },
                    onReschedule = { rescheduleDayId = it },
                    onRequestCancel = { cancelDayId = it },
                    onPayDay = { dailyPaymentDayIds = listOf(it) },
                    onRequestReopen = { reopenDailyPaymentId = it },
                    onAttachReceipt = { paymentId ->
                        launchReceiptPicker(ReceiptTarget.DailyPayment(paymentId))
                    },
                    onOpenReceipts = { paymentId ->
                        receiptsTargetKey = DAILY_RECEIPT_PREFIX + paymentId
                    },
                    onShowFailure = { showFailure(it) }
                )
            } else {
                MonthlyPagamentosList(
                    state = state,
                    profile = profile,
                    viewModel = viewModel,
                    onShowEmployees = { showEmployeeSwitcher = true },
                    onPickMonth = { showMonthPicker = true },
                    onRegisterPayment = { installmentId -> paymentTargetId = installmentId },
                    onRequestReopen = { installmentId -> reopenInstallmentTargetId = installmentId },
                    onOpenAbsences = { installment ->
                        viewModel.absenceSelection(installment.id)
                            .onSuccess { selection ->
                                absencesDialogState = AbsencesDialogState(installment, selection)
                            }
                            .onFailure { showFailure(it) }
                    },
                    onAttachReceipt = { installmentId ->
                        launchReceiptPicker(ReceiptTarget.Installment(installmentId))
                    },
                    onOpenReceipts = { installmentId ->
                        receiptsTargetKey = INSTALLMENT_RECEIPT_PREFIX + installmentId
                    },
                    onShowFailure = { showFailure(it) }
                )
            }
        }
    }

    if (showEmployeeSwitcher) {
        EmployeeSwitcherSheet(
            employees = state.employees,
            activeProfile = profile,
            onDismiss = { showEmployeeSwitcher = false },
            onSelect = { employeeId ->
                viewModel.setActiveEmployee(employeeId).onFailure { showFailure(it) }
                showEmployeeSwitcher = false
            },
            onManage = {
                showEmployeeSwitcher = false
                onNavigateToEmployees()
            }
        )
    }
    if (showMonthPicker) {
        MonthPickerSheet(
            selectedMonth = state.selectedMonth,
            onSelect = { month ->
                viewModel.selectMonth(month)
                showMonthPicker = false
            },
            onDismiss = { showMonthPicker = false }
        )
    }
    paymentTargetId?.let { id ->
        state.installments.firstOrNull { it.id == id }?.let { installment ->
            PaymentReceivedSheet(
                installment = installment,
                viewModel = viewModel,
                onDismiss = { paymentTargetId = null }
            )
        }
    }
    absencesDialogState?.let { dialogState ->
        AbsencesSheet(
            installment = dialogState.installment,
            selection = dialogState.selection,
            viewModel = viewModel,
            onDismiss = { absencesDialogState = null }
        )
    }
    reopenInstallmentTargetId?.let { id ->
        if (state.installments.any { it.id == id }) {
            ConfirmDialog(
                title = stringResource(R.string.reopen_installment_title),
                message = stringResource(R.string.reopen_installment_message),
                confirmLabel = stringResource(R.string.confirm),
                onConfirm = {
                    viewModel.reopenInstallment(id).onFailure { showFailure(it) }
                    reopenInstallmentTargetId = null
                },
                onDismiss = { reopenInstallmentTargetId = null }
            )
        }
    }
    receiptsTargetKey?.let { key ->
        val receipts = if (key.startsWith(INSTALLMENT_RECEIPT_PREFIX)) {
            state.installmentReceipts[key.removePrefix(INSTALLMENT_RECEIPT_PREFIX)].orEmpty()
        } else {
            state.dailyPaymentReceipts[key.removePrefix(DAILY_RECEIPT_PREFIX)].orEmpty()
        }
        ReceiptsSheet(
            receipts = receipts,
            onAttach = {
                if (key.startsWith(INSTALLMENT_RECEIPT_PREFIX)) {
                    launchReceiptPicker(ReceiptTarget.Installment(key.removePrefix(INSTALLMENT_RECEIPT_PREFIX)))
                } else {
                    launchReceiptPicker(ReceiptTarget.DailyPayment(key.removePrefix(DAILY_RECEIPT_PREFIX)))
                }
            },
            onOpen = { receipt -> openReceipt(receipt) },
            onRemove = { receipt ->
                viewModel.removeReceipt(receipt).onFailure { showFailure(it) }
            },
            onDismiss = { receiptsTargetKey = null }
        )
    }
    if (showNewDaySheet) {
        NewDailyDaySheet(
            viewModel = viewModel,
            onDismiss = { showNewDaySheet = false }
        )
    }
    rescheduleDayId?.let { id ->
        state.dailyDays.firstOrNull { it.id == id }?.let { day ->
            RescheduleDaySheet(
                day = day,
                viewModel = viewModel,
                onDismiss = { rescheduleDayId = null }
            )
        }
    }
    cancelDayId?.let { id ->
        if (state.dailyDays.any { it.id == id }) {
            ConfirmDialog(
                title = stringResource(R.string.daily_cancel_title),
                message = stringResource(R.string.daily_cancel_message),
                confirmLabel = stringResource(R.string.confirm),
                onConfirm = {
                    viewModel.cancelDailyDay(id).onFailure { showFailure(it) }
                    cancelDayId = null
                },
                onDismiss = { cancelDayId = null },
                destructive = true
            )
        }
    }
    if (showPaymentSelection) {
        DailyPaymentSelectionSheet(
            unpaidDays = unpaidWorkedDays,
            onContinue = { chosen ->
                showPaymentSelection = false
                dailyPaymentDayIds = chosen.map { it.id }
            },
            onDismiss = { showPaymentSelection = false }
        )
    }
    dailyPaymentDayIds?.let { ids ->
        val days = ids.mapNotNull { id -> state.dailyDays.firstOrNull { it.id == id } }
        if (days.size == ids.size && days.isNotEmpty()) {
            DailyPaymentFormSheet(
                days = days,
                viewModel = viewModel,
                onDismiss = { dailyPaymentDayIds = null }
            )
        }
    }
    reopenDailyPaymentId?.let { paymentId ->
        ConfirmDialog(
            title = stringResource(R.string.daily_reopen_title),
            message = stringResource(R.string.daily_reopen_message),
            confirmLabel = stringResource(R.string.confirm),
            onConfirm = {
                viewModel.reopenDailyPayment(paymentId).onFailure { showFailure(it) }
                reopenDailyPaymentId = null
            },
            onDismiss = { reopenDailyPaymentId = null },
            destructive = true
        )
    }
}

@Composable
private fun MonthlyPagamentosList(
    state: SalaryUiState,
    profile: SalaryProfile,
    viewModel: SalaryViewModel,
    onShowEmployees: () -> Unit,
    onPickMonth: () -> Unit,
    onRegisterPayment: (String) -> Unit,
    onRequestReopen: (String) -> Unit,
    onOpenAbsences: (Installment) -> Unit,
    onAttachReceipt: (String) -> Unit,
    onOpenReceipts: (String) -> Unit,
    onShowFailure: (Throwable?) -> Unit
) {
    val listState = rememberLazyListState()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "employee_header") {
            EmployeeHeader(profile = profile, onClick = onShowEmployees)
        }
        item(key = "monthly_competence") {
            MonthlyCompetenceCard(
                month = state.selectedMonth,
                onPrevious = { viewModel.selectMonth(state.selectedMonth.minusMonths(1)) },
                onNext = { viewModel.selectMonth(state.selectedMonth.plusMonths(1)) },
                onPickMonth = onPickMonth,
                onGenerate = {
                    viewModel.generateMonth(state.selectedMonth).onFailure { onShowFailure(it) }
                }
            )
        }
        item(key = "installments_header") {
            SectionHeader(
                title = stringResource(R.string.installments_header),
                trailing = if (state.installments.isNotEmpty()) {
                    pluralStringResource(
                        R.plurals.installment_count,
                        state.installments.size,
                        state.installments.size
                    )
                } else {
                    null
                },
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        if (state.installments.isEmpty()) {
            item(key = "installments_empty") {
                EmptyStateCard(
                    title = stringResource(R.string.empty_installments),
                    hint = stringResource(R.string.empty_installments_hint)
                )
            }
        } else {
            val nextUnpaidId = state.installments.firstOrNull { "UNPAID" == it.status }?.id
            items(state.installments, key = { it.id }) { installment ->
                InstallmentCard(
                    installment = installment,
                    nextUp = installment.id == nextUnpaidId,
                    expanded = installment.id in state.expandedInstallmentIds,
                    receiptCount = state.installmentReceipts[installment.id]?.size ?: 0,
                    onToggle = { viewModel.toggleInstallmentExpanded(installment.id) },
                    onRegisterPayment = { onRegisterPayment(installment.id) },
                    onRequestReopen = { onRequestReopen(installment.id) },
                    onOpenAbsences = { onOpenAbsences(installment) },
                    onAttachReceipt = { onAttachReceipt(installment.id) },
                    onOpenReceipts = { onOpenReceipts(installment.id) },
                    modifier = Modifier.animateItem()
                )
            }
        }
        item(key = "calendar_footnote") {
            Text(
                text = stringResource(R.string.calendar_coverage_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
            )
        }
    }
}

@Composable
private fun DailyPagamentosList(
    state: SalaryUiState,
    profile: SalaryProfile,
    unpaidWorkedDays: List<DailyWorkDay>,
    viewModel: SalaryViewModel,
    onShowEmployees: () -> Unit,
    onPayPending: () -> Unit,
    onReschedule: (String) -> Unit,
    onRequestCancel: (String) -> Unit,
    onPayDay: (String) -> Unit,
    onRequestReopen: (String?) -> Unit,
    onAttachReceipt: (String) -> Unit,
    onOpenReceipts: (String) -> Unit,
    onShowFailure: (Throwable?) -> Unit
) {
    val listState = rememberLazyListState()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "employee_header") {
            EmployeeHeader(profile = profile, onClick = onShowEmployees)
        }
        item(key = "daily_pending_summary") {
            DailyPendingSummaryCard(
                pendingCount = unpaidWorkedDays.size,
                pendingTotalCents = unpaidWorkedDays.sumOf { it.expectedTotalCents },
                onPay = onPayPending
            )
        }
        item(key = "daily_section_header") {
            SectionHeader(
                title = stringResource(R.string.daily_section_title),
                trailing = if (state.dailyDays.isNotEmpty()) {
                    pluralStringResource(
                        R.plurals.daily_day_count,
                        state.dailyDays.size,
                        state.dailyDays.size
                    )
                } else {
                    null
                },
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        if (state.dailyDays.isEmpty()) {
            item(key = "daily_empty") {
                EmptyStateCard(
                    title = stringResource(R.string.daily_empty),
                    hint = stringResource(R.string.daily_empty_hint)
                )
            }
        } else {
            items(state.dailyDays, key = { it.id }) { day ->
                val paymentId = day.paymentId
                DailyDayCard(
                    day = day,
                    expanded = day.id in state.expandedDailyDayIds,
                    receiptCount = paymentId?.let { state.dailyPaymentReceipts[it]?.size } ?: 0,
                    onToggle = { viewModel.toggleDailyDayExpanded(day.id) },
                    onMarkWorked = { viewModel.markDailyDayWorked(day.id).onFailure { onShowFailure(it) } },
                    onReschedule = { onReschedule(day.id) },
                    onRequestCancel = { onRequestCancel(day.id) },
                    onPayDay = { onPayDay(day.id) },
                    onRequestReopen = { onRequestReopen(paymentId) },
                    onAttachReceipt = {
                        if (paymentId != null) onAttachReceipt(paymentId)
                    },
                    onOpenReceipts = {
                        if (paymentId != null) onOpenReceipts(paymentId)
                    },
                    modifier = Modifier.animateItem()
                )
            }
        }
        item(key = "daily_footnote") {
            Text(
                text = stringResource(
                    R.string.daily_footnote,
                    formatCents(profile.dailyRateCents),
                    formatCents(profile.transportDailyCents)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
            )
        }
    }
}

@Composable
private fun EmployeeHeader(
    profile: SalaryProfile,
    onClick: () -> Unit
) {
    val name = profile.personName.ifBlank { stringResource(R.string.employee_default_name) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = workModeLabel(profile.workMode),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Text(
                    text = stringResource(R.string.calendar_selected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(R.string.employee_switcher_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmployeeSwitcherSheet(
    employees: List<SalaryProfile>,
    activeProfile: SalaryProfile,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onManage: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.employee_switcher_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                employees.forEach { employee ->
                    val selected = employee.id == activeProfile.id
                    val mode = workModeLabel(employee.workMode)
                    val supporting = if (selected) {
                        stringResource(R.string.employee_current_mode, mode, stringResource(R.string.employee_current_badge))
                    } else {
                        mode
                    }
                    ListItem(
                        headlineContent = {
                            Text(employee.personName.ifBlank { stringResource(R.string.employee_default_name) })
                        },
                        supportingContent = { Text(supporting) },
                        trailingContent = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = stringResource(R.string.employee_current_badge),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.clickable(role = Role.Button) { onSelect(employee.id) }
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.employee_manage)) },
                    leadingContent = {
                        Icon(imageVector = Icons.Filled.Person, contentDescription = null)
                    },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onManage)
                )
            }
        }
    }
}
