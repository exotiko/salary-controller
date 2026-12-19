package br.com.salarycontroller.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.salarycontroller.R
import br.com.salarycontroller.data.SalaryProfile
import br.com.salarycontroller.data.WorkMode
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.components.FormSheet
import br.com.salarycontroller.ui.components.SheetTextField
import br.com.salarycontroller.ui.components.TimePickerField
import br.com.salarycontroller.ui.formatCents
import br.com.salarycontroller.ui.parseCents

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSheet(
    profile: SalaryProfile,
    isNew: Boolean,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    val stateKey = "${profile.id}-$isNew"
    var name by rememberSaveable(stateKey) { mutableStateOf(profile.personName) }
    var firstAmount by rememberSaveable(stateKey) { mutableStateOf(formatCents(profile.firstExpectedCents)) }
    var secondAmount by rememberSaveable(stateKey) { mutableStateOf(formatCents(profile.secondExpectedCents)) }
    var reminderHour by rememberSaveable(stateKey) { mutableIntStateOf(profile.reminderHour) }
    var reminderMinute by rememberSaveable(stateKey) { mutableIntStateOf(profile.reminderMinute) }
    var dailyRate by rememberSaveable(stateKey) { mutableStateOf(formatCents(profile.dailyRateCents)) }
    var mode by rememberSaveable(stateKey) { mutableStateOf(profile.workMode) }
    var transport by rememberSaveable(stateKey) { mutableStateOf(formatCents(profile.transportDailyCents)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    FormSheet(
        title = stringResource(
            if (isNew) R.string.profile_dialog_title_new else R.string.profile_dialog_title_edit
        ),
        onDismissRequest = onDismiss,
        errorMessage = errorMessage,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = {
                try {
                    val parsedFirst = parseCents(firstAmount)
                    val parsedSecond = parseCents(secondAmount)
                    val parsedTransport = parseCents(transport)
                    val parsedDailyRate = parseCents(dailyRate)
                    val result = if (isNew) {
                        viewModel.addEmployee(
                            name, parsedFirst, parsedSecond, parsedTransport,
                            reminderHour, reminderMinute, mode, parsedDailyRate
                        )
                    } else {
                        viewModel.saveProfile(
                            profile.id, name, parsedFirst, parsedSecond, parsedTransport,
                            reminderHour, reminderMinute, mode, parsedDailyRate
                        )
                    }
                    result.onSuccess { onDismiss() }
                    result.onFailure { errorMessage = it.message ?: "" }
                } catch (e: IllegalArgumentException) {
                    errorMessage = e.message ?: ""
                }
            }) {
                Text(
                    stringResource(
                        if (isNew) R.string.profile_add_action else R.string.save
                    )
                )
            }
        }
    ) {
        SheetTextField(
            value = name,
            onValueChange = { name = it; errorMessage = null },
            label = stringResource(R.string.profile_name_label)
        )
        SheetTextField(
            value = firstAmount,
            onValueChange = { firstAmount = it; errorMessage = null },
            label = stringResource(R.string.profile_first_label),
            keyboardType = KeyboardType.Decimal
        )
        SheetTextField(
            value = secondAmount,
            onValueChange = { secondAmount = it; errorMessage = null },
            label = stringResource(R.string.profile_second_label),
            keyboardType = KeyboardType.Decimal
        )
        TimePickerField(
            label = stringResource(R.string.profile_reminder_time_label),
            hour = reminderHour,
            minute = reminderMinute,
            onTimeSelected = { hour, minute ->
                reminderHour = hour
                reminderMinute = minute
                errorMessage = null
            }
        )
        SheetTextField(
            value = dailyRate,
            onValueChange = { dailyRate = it; errorMessage = null },
            label = stringResource(R.string.profile_daily_rate_label),
            keyboardType = KeyboardType.Decimal
        )
        Text(
            text = stringResource(R.string.profile_mode_label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = WorkMode.MONTHLY == mode,
                onClick = {
                    mode = WorkMode.MONTHLY
                    errorMessage = null
                },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
            ) {
                Text(stringResource(R.string.work_mode_monthly))
            }
            SegmentedButton(
                selected = WorkMode.DAILY == mode,
                onClick = {
                    mode = WorkMode.DAILY
                    errorMessage = null
                },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
            ) {
                Text(stringResource(R.string.work_mode_daily))
            }
        }
        SheetTextField(
            value = transport,
            onValueChange = { transport = it; errorMessage = null },
            label = stringResource(
                if (WorkMode.DAILY == mode) R.string.profile_transport_daily_label
                else R.string.profile_transport_monthly_label
            ),
            keyboardType = KeyboardType.Decimal,
            imeAction = ImeAction.Done
        )
    }
}
