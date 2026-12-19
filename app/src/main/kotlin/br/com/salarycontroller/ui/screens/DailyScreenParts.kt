package br.com.salarycontroller.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.salarycontroller.R
import br.com.salarycontroller.data.DailyWorkDay
import br.com.salarycontroller.ui.DATE_FORMAT
import br.com.salarycontroller.ui.DAY_MONTH_FORMAT
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.components.DateBadge
import br.com.salarycontroller.ui.components.DatePickerField
import br.com.salarycontroller.ui.components.ExpandableCard
import br.com.salarycontroller.ui.components.FormSheet
import br.com.salarycontroller.ui.components.SheetTextField
import br.com.salarycontroller.ui.formatCents
import br.com.salarycontroller.ui.formatDate
import br.com.salarycontroller.ui.manausToday
import br.com.salarycontroller.ui.parseCents
import java.time.LocalDate

@Composable
fun DailyPendingSummaryCard(
    pendingCount: Int,
    pendingTotalCents: Long,
    onPay: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.daily_pending_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (pendingCount == 0) {
                    stringResource(R.string.daily_no_pending)
                } else {
                    pluralStringResource(R.plurals.daily_pending_days, pendingCount, pendingCount)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (pendingCount > 0) {
                Text(
                    text = stringResource(R.string.daily_pending_total, formatCents(pendingTotalCents)),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            FilledTonalButton(
                onClick = onPay,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.daily_pay_action))
            }
        }
    }
}

private fun dailyStatusTitleText(day: DailyWorkDay, planned: String, cancelled: String, paid: String, waiting: String): String =
    when (day.status) {
        DailyWorkDay.PLANNED -> planned
        DailyWorkDay.CANCELLED -> cancelled
        DailyWorkDay.WORKED -> if (day.isPaid) paid else waiting
        else -> day.status
    }

@Composable
fun DailyDayCard(
    day: DailyWorkDay,
    expanded: Boolean,
    receiptCount: Int,
    onToggle: () -> Unit,
    onMarkWorked: () -> Unit,
    onReschedule: () -> Unit,
    onRequestCancel: () -> Unit,
    onPayDay: () -> Unit,
    onRequestReopen: () -> Unit,
    onAttachReceipt: () -> Unit,
    onOpenReceipts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val date = LocalDate.parse(day.workDate)
    val statusTitle = dailyStatusTitleText(
        day = day,
        planned = stringResource(R.string.daily_status_planned),
        cancelled = stringResource(R.string.daily_status_cancelled),
        paid = stringResource(R.string.daily_status_worked_paid),
        waiting = stringResource(R.string.daily_status_worked_waiting)
    )
    ExpandableCard(
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier,
        header = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DateBadge(date = date, emphasized = day.status == DailyWorkDay.PLANNED)
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(
                        text = statusTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = formatCents(day.expectedTotalCents),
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
            Text(
                text = stringResource(
                    R.string.daily_expected_breakdown,
                    formatCents(day.dailyRateCents),
                    formatCents(day.transportDailyCents)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (day.status == DailyWorkDay.WORKED) {
                if (day.isPaid) {
                    val group = if (day.paymentDayCount > 1) {
                        " " + stringResource(R.string.daily_paid_group, day.paymentDayCount)
                    } else {
                        ""
                    }
                    Text(
                        text = stringResource(
                            R.string.daily_paid_info,
                            formatDate(day.paymentReceivedDate),
                            formatCents(day.paymentActualCents ?: 0L),
                            group
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text(
                        text = stringResource(R.string.daily_awaiting_payment),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            when (day.status) {
                DailyWorkDay.PLANNED -> {
                    FilledTonalButton(
                        onClick = onMarkWorked,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    ) {
                        Text(stringResource(R.string.daily_mark_worked))
                    }
                    TextButton(onClick = onReschedule, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.daily_reschedule))
                    }
                    TextButton(onClick = onRequestCancel, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.daily_cancel_day))
                    }
                }
                DailyWorkDay.CANCELLED -> {
                    FilledTonalButton(
                        onClick = onReschedule,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    ) {
                        Text(stringResource(R.string.daily_reschedule))
                    }
                }
                DailyWorkDay.WORKED -> {
                    if (!day.isPaid) {
                        FilledTonalButton(
                            onClick = onPayDay,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                        ) {
                            Text(stringResource(R.string.daily_pay_this_day))
                        }
                    } else {
                        TextButton(
                            onClick = onRequestReopen,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                        ) {
                            Text(stringResource(R.string.daily_reopen_payment))
                        }
                        TextButton(onClick = onAttachReceipt, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.attach_receipt))
                        }
                        TextButton(onClick = onOpenReceipts, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.receipts_button, receiptCount))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NewDailyDaySheet(
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    var mode by rememberSaveable { mutableStateOf<String?>(null) }
    var dateEpochDay by rememberSaveable { mutableLongStateOf(manausToday().toEpochDay()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val selectedDate = LocalDate.ofEpochDay(dateEpochDay)
    val title = when (mode) {
        DailyWorkDay.PLANNED -> stringResource(R.string.daily_schedule_work_day)
        DailyWorkDay.WORKED -> stringResource(R.string.daily_add_worked_day)
        else -> stringResource(R.string.daily_new_day_title)
    }

    FormSheet(
        title = title,
        onDismissRequest = onDismiss,
        errorMessage = errorMessage,
        actions = {
            if (mode == null) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(onClick = {
                    val selectedMode = mode ?: return@Button
                    viewModel.addDailyDay(selectedDate, selectedMode)
                        .onSuccess { onDismiss() }
                        .onFailure { errorMessage = it.message ?: "" }
                }) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    ) {
        if (mode == null) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.daily_schedule_work_day)) },
                supportingContent = { Text(stringResource(R.string.daily_schedule_work_day_subtitle)) },
                leadingContent = {
                    Icon(imageVector = Icons.Filled.DateRange, contentDescription = null)
                },
                modifier = Modifier.clickable(role = Role.Button) {
                    mode = DailyWorkDay.PLANNED
                    errorMessage = null
                }
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.daily_add_worked_day)) },
                supportingContent = { Text(stringResource(R.string.daily_add_worked_day_subtitle)) },
                leadingContent = {
                    Icon(imageVector = Icons.Filled.Check, contentDescription = null)
                },
                modifier = Modifier.clickable(role = Role.Button) {
                    mode = DailyWorkDay.WORKED
                    errorMessage = null
                }
            )
        } else {
            DatePickerField(
                label = stringResource(
                    if (mode == DailyWorkDay.PLANNED) R.string.daily_planned_date_label else R.string.daily_worked_date_label
                ),
                date = selectedDate,
                onDateSelected = { dateEpochDay = it.toEpochDay() }
            )
        }
    }
}

@Composable
fun RescheduleDaySheet(
    day: DailyWorkDay,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    var dateEpochDay by rememberSaveable(day.id) {
        mutableLongStateOf(LocalDate.parse(day.workDate).toEpochDay())
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val selectedDate = LocalDate.ofEpochDay(dateEpochDay)

    FormSheet(
        title = stringResource(R.string.daily_reschedule_title),
        onDismissRequest = onDismiss,
        errorMessage = errorMessage,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = {
                viewModel.rescheduleDailyDay(day.id, selectedDate)
                    .onSuccess { onDismiss() }
                    .onFailure { errorMessage = it.message ?: "" }
            }) {
                Text(stringResource(R.string.save))
            }
        }
    ) {
        DatePickerField(
            label = stringResource(R.string.daily_reschedule_date_label),
            date = selectedDate,
            onDateSelected = { dateEpochDay = it.toEpochDay() }
        )
    }
}

@Composable
fun DailyPaymentSelectionSheet(
    unpaidDays: List<DailyWorkDay>,
    onContinue: (List<DailyWorkDay>) -> Unit,
    onDismiss: () -> Unit
) {
    val selected = remember { mutableStateOf(emptySet<String>()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val total = unpaidDays.filter { it.id in selected.value }.sumOf { it.expectedTotalCents }

    FormSheet(
        title = stringResource(R.string.daily_select_days_title),
        onDismissRequest = onDismiss,
        errorMessage = errorMessage,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = {
                val chosen = unpaidDays.filter { it.id in selected.value }
                if (chosen.isEmpty()) {
                    errorMessage = context.getString(R.string.daily_select_days_required)
                } else {
                    onContinue(chosen)
                }
            }) {
                Text(stringResource(R.string.continue_action))
            }
        }
    ) {
        Text(
            text = stringResource(R.string.daily_select_days_total, formatCents(total)),
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface
        )
        unpaidDays.forEach { day ->
            val checked = day.id in selected.value
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Checkbox) {
                        selected.value = if (checked) selected.value - day.id else selected.value + day.id
                        errorMessage = null
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Column(modifier = Modifier.padding(start = 8.dp)) {
                    Text(
                        text = LocalDate.parse(day.workDate).format(DATE_FORMAT),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = formatCents(day.expectedTotalCents),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun DailyPaymentFormSheet(
    days: List<DailyWorkDay>,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    val expected = days.sumOf { it.expectedTotalCents }
    var amountText by rememberSaveable(days.joinToString(",") { it.id }) {
        mutableStateOf(formatCents(expected))
    }
    var dateEpochDay by rememberSaveable { mutableLongStateOf(manausToday().toEpochDay()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val selectedDate = LocalDate.ofEpochDay(dateEpochDay)
    val title = if (days.size == 1) {
        stringResource(R.string.daily_payment_title_single)
    } else {
        stringResource(R.string.daily_payment_title_group)
    }
    val summary = stringResource(
        R.string.daily_payment_summary,
        days.joinToString(", ") { LocalDate.parse(it.workDate).format(DAY_MONTH_FORMAT) },
        formatCents(expected)
    )

    FormSheet(
        title = title,
        onDismissRequest = onDismiss,
        errorMessage = errorMessage,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = {
                try {
                    val cents = parseCents(amountText)
                    viewModel.recordDailyPayment(days.map { it.id }, cents, selectedDate)
                        .onSuccess { onDismiss() }
                        .onFailure { errorMessage = it.message ?: "" }
                } catch (e: IllegalArgumentException) {
                    errorMessage = e.message ?: ""
                }
            }) {
                Text(stringResource(R.string.save))
            }
        }
    ) {
        Text(
            text = summary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        SheetTextField(
            value = amountText,
            onValueChange = { amountText = it; errorMessage = null },
            label = stringResource(R.string.daily_payment_actual_label),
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
