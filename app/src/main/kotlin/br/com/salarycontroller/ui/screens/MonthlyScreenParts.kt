package br.com.salarycontroller.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.salarycontroller.R
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.Installment
import br.com.salarycontroller.receipts.ReceiptStore
import br.com.salarycontroller.ui.AbsenceSelection
import br.com.salarycontroller.ui.ABSENCE_DAY_FORMAT
import br.com.salarycontroller.ui.DAY_MONTH_FORMAT
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.components.AmountRow
import br.com.salarycontroller.ui.components.DateBadge
import br.com.salarycontroller.ui.components.DatePickerField
import br.com.salarycontroller.ui.components.ExpandableCard
import br.com.salarycontroller.ui.components.FormSheet
import br.com.salarycontroller.ui.components.SheetTextField
import br.com.salarycontroller.ui.formatCents
import br.com.salarycontroller.ui.formatDate
import br.com.salarycontroller.ui.formatMonthYear
import br.com.salarycontroller.ui.manausToday
import br.com.salarycontroller.ui.parseCents
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun MonthlyCompetenceCard(
    month: YearMonth,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPickMonth: () -> Unit,
    onGenerate: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onPrevious,
                    enabled = month.year == CalendarEngine.COVERAGE_YEAR && month.monthValue > 1
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.month_previous_description)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.monthly_competence_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AnimatedContent(
                        targetState = month,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                        label = "competence_month"
                    ) { targetMonth ->
                        TextButton(onClick = onPickMonth) {
                            Text(
                                text = formatMonthYear(targetMonth),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.month_picker_open),
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onNext,
                    enabled = month.year == CalendarEngine.COVERAGE_YEAR && month.monthValue < 12
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.month_next_description)
                    )
                }
            }
            Button(
                onClick = onGenerate,
                modifier = Modifier.fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = month,
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                    label = "generate_month_label"
                ) { targetMonth ->
                    Text(stringResource(R.string.month_generate, formatMonthYear(targetMonth)))
                }
            }
        }
    }
}

@Composable
fun MonthPickerSheet(
    selectedMonth: YearMonth,
    onSelect: (YearMonth) -> Unit,
    onDismiss: () -> Unit
) {
    FormSheet(
        title = stringResource(R.string.month_picker_title),
        onDismissRequest = onDismiss,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    ) {
        for (monthValue in 1..12) {
            val month = YearMonth.of(CalendarEngine.COVERAGE_YEAR, monthValue)
            val selected = month == selectedMonth
            ListItem(
                headlineContent = { Text(formatMonthYear(month)) },
                leadingContent = {
                    RadioButton(selected = selected, onClick = null)
                },
                modifier = Modifier.clickable(role = Role.Button) { onSelect(month) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstallmentCard(
    installment: Installment,
    nextUp: Boolean,
    expanded: Boolean,
    receiptCount: Int,
    onToggle: () -> Unit,
    onRegisterPayment: () -> Unit,
    onRequestReopen: () -> Unit,
    onOpenAbsences: () -> Unit,
    onAttachReceipt: () -> Unit,
    onOpenReceipts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val due = LocalDate.parse(installment.dueDate)
    val received = "RECEIVED" == installment.status
    val transportCents = InstallmentPlanner.transportCents(
        installment.transportWeekBusinessDays, installment.absenceCount, installment.transportDailyCents
    )
    val totalCents = installment.expectedCents + transportCents
    val sequenceLabel = if (installment.sequence == 1) {
        stringResource(R.string.installment_sequence_first)
    } else {
        stringResource(R.string.installment_sequence_second)
    }
    ExpandableCard(
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier,
        header = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DateBadge(date = due, emphasized = nextUp)
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = sequenceLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (nextUp) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = stringResource(R.string.next_unpaid_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    val nominal = installment.nominalDate
                    if (nominal != null && nominal != installment.dueDate) {
                        Text(
                            text = stringResource(
                                R.string.installment_nominal_adjusted,
                                LocalDate.parse(nominal).format(DAY_MONTH_FORMAT),
                                due.format(DAY_MONTH_FORMAT)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    InstallmentStatusRow(installment = installment, received = received)
                    Text(
                        text = formatCents(totalCents),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    ) {
        HorizontalDivider(modifier = Modifier.padding(bottom = 12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AmountRow(
                label = stringResource(R.string.salary_label),
                value = formatCents(installment.expectedCents)
            )
            AmountRow(
                label = stringResource(R.string.transport_label),
                value = formatCents(transportCents),
                supportingText = transportBasisText(installment)
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            AmountRow(
                label = stringResource(R.string.total_label),
                value = formatCents(totalCents),
                emphasize = true
            )
            if (received) {
                AmountRow(
                    label = stringResource(R.string.received_amount_label),
                    value = formatCents(installment.actualCents ?: 0L)
                )
            }
            if (received) {
                FilledTonalButton(
                    onClick = onRegisterPayment,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                ) {
                    Text(stringResource(R.string.edit_receipt))
                }
                TextButton(
                    onClick = onRequestReopen,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.mark_waiting))
                }
            } else {
                FilledTonalButton(
                    onClick = onRegisterPayment,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                ) {
                    Text(stringResource(R.string.register_receipt))
                }
                TextButton(
                    onClick = onOpenAbsences,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.absences_button, installment.absenceCount))
                }
            }
            TextButton(
                onClick = onAttachReceipt,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.attach_receipt))
            }
            TextButton(
                onClick = onOpenReceipts,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.receipts_button, receiptCount))
            }
        }
    }
}

@Composable
private fun InstallmentStatusRow(installment: Installment, received: Boolean) {
    val dotColor = if (received) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val textColor = if (received) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val label = if (received) {
        stringResource(R.string.status_received_on, formatDate(installment.receivedDate))
    } else {
        stringResource(R.string.status_waiting)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 4.dp)
    ) {
        Surface(
            color = dotColor,
            shape = CircleShape,
            modifier = Modifier.size(8.dp)
        ) {}
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

@Composable
fun transportBasisText(installment: Installment): String {
    val periodStartText = installment.transportWeekStart ?: return stringResource(R.string.transport_not_calculated)
    val start = LocalDate.parse(periodStartText)
    val end = InstallmentPlanner.paymentPeriodEnd(installment.year, installment.month, installment.sequence)
    val days = pluralStringResource(
        R.plurals.transport_days, installment.transportWeekBusinessDays, installment.transportWeekBusinessDays
    )
    val absences = if (installment.absenceCount == 0) {
        ""
    } else {
        " " + pluralStringResource(R.plurals.transport_absences, installment.absenceCount, installment.absenceCount)
    }
    return stringResource(
        R.string.transport_basis,
        start.format(DAY_MONTH_FORMAT),
        end.format(DAY_MONTH_FORMAT),
        days,
        absences
    )
}

@Composable
fun PaymentReceivedSheet(
    installment: Installment,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    val initialDate = installment.receivedDate?.let { LocalDate.parse(it) } ?: manausToday()
    var amountText by rememberSaveable(installment.id) {
        mutableStateOf(formatCents(installment.actualCents ?: installment.expectedCents))
    }
    var dateEpochDay by rememberSaveable(installment.id) { mutableLongStateOf(initialDate.toEpochDay()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val selectedDate = LocalDate.ofEpochDay(dateEpochDay)

    FormSheet(
        title = stringResource(R.string.payment_title),
        onDismissRequest = onDismiss,
        errorMessage = errorMessage,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = {
                try {
                    val cents = parseCents(amountText)
                    val result = viewModel.recordInstallmentPayment(installment.id, cents, selectedDate)
                    result.onSuccess { onDismiss() }
                    result.onFailure { errorMessage = it.message ?: "" }
                } catch (e: IllegalArgumentException) {
                    errorMessage = e.message ?: ""
                }
            }) {
                Text(stringResource(R.string.save))
            }
        }
    ) {
        SheetTextField(
            value = amountText,
            onValueChange = { amountText = it; errorMessage = null },
            label = stringResource(R.string.actual_received_label),
            keyboardType = KeyboardType.Decimal,
            imeAction = ImeAction.Done
        )
        DatePickerField(
            label = stringResource(R.string.received_date_label),
            date = selectedDate,
            onDateSelected = { dateEpochDay = it.toEpochDay() }
        )
    }
}

@Composable
fun AbsencesSheet(
    installment: Installment,
    selection: AbsenceSelection,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    val selectedDates = remember(installment.id) { mutableStateOf(selection.selectedDates) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val sequenceLabel = if (installment.sequence == 1) {
        stringResource(R.string.installment_sequence_first)
    } else {
        stringResource(R.string.installment_sequence_second)
    }

    FormSheet(
        title = stringResource(R.string.absences_sheet_title, sequenceLabel),
        onDismissRequest = onDismiss,
        errorMessage = errorMessage,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = {
                val result = viewModel.saveAbsences(installment.id, selectedDates.value)
                result.onSuccess { onDismiss() }
                result.onFailure { errorMessage = it.message ?: "" }
            }) {
                Text(stringResource(R.string.save))
            }
        }
    ) {
        Text(
            text = stringResource(R.string.absences_sheet_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        selection.businessDays.forEach { day ->
            val iso = day.toString()
            val checked = iso in selectedDates.value
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Checkbox) {
                        selectedDates.value = if (checked) selectedDates.value - iso else selectedDates.value + iso
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(
                    text = day.format(ABSENCE_DAY_FORMAT).replace(".", ""),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

@Composable
fun ReceiptsSheet(
    receipts: List<ReceiptStore.Receipt>,
    onAttach: () -> Unit,
    onOpen: (ReceiptStore.Receipt) -> Unit,
    onRemove: (ReceiptStore.Receipt) -> Unit,
    onDismiss: () -> Unit
) {
    FormSheet(
        title = stringResource(R.string.receipts_title),
        onDismissRequest = onDismiss,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    ) {
        if (receipts.isEmpty()) {
            Text(
                text = stringResource(R.string.no_receipts),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            receipts.forEach { receipt ->
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            text = receipt.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (receipt.blobState != "LOCAL") {
                            Text(
                                text = stringResource(R.string.receipt_syncing),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (receipt.blobState == "LOCAL") {
                                TextButton(onClick = { onOpen(receipt) }) {
                                    Text(stringResource(R.string.open))
                                }
                            }
                            TextButton(onClick = { onRemove(receipt) }) {
                                Text(stringResource(R.string.remove))
                            }
                        }
                    }
                }
            }
        }
        OutlinedButton(
            onClick = onAttach,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.attach_receipt))
        }
    }
}
