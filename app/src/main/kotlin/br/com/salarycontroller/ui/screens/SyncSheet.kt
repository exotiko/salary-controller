package br.com.salarycontroller.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import br.com.salarycontroller.R
import br.com.salarycontroller.data.WorkMode
import br.com.salarycontroller.sync.TrustedWifiManager
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.SyncConflictItem
import br.com.salarycontroller.ui.SyncUiState
import br.com.salarycontroller.ui.components.FormSheet
import br.com.salarycontroller.ui.components.SheetTextField
import br.com.salarycontroller.ui.formatCents
import br.com.salarycontroller.ui.formatDate
import br.com.salarycontroller.ui.workModeLabel
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun SyncSheet(
    sync: SyncUiState,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val wifiManager = remember(context) { TrustedWifiManager(context) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result.isNotEmpty() && result.values.all { it }
        viewModel.onWifiPermissionResult(granted)
    }
    var selectedConflict by remember { mutableStateOf<SyncConflictItem?>(null) }
    var confirmForget by remember { mutableStateOf(false) }
    val dismiss = {
        viewModel.clearSharedPairingCode()
        onDismiss()
    }
    LaunchedEffect(sync.sharedPairingCode, sync.sharedPairingCodeExpiresAtMillis) {
        val expiresAt = sync.sharedPairingCodeExpiresAtMillis
        if (sync.sharedPairingCode != null && expiresAt != null) {
            val remaining = expiresAt - System.currentTimeMillis()
            if (remaining > 0) delay(remaining)
            viewModel.expireSharedPairingCode()
        }
    }

    FormSheet(
        title = stringResource(R.string.sync_title),
        onDismissRequest = dismiss,
        actions = {
            TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) }
        }
    ) {
        if (!sync.paired) {
            SheetTextField(
                value = sync.pairingCodeInput,
                onValueChange = viewModel::syncPairingCodeInputChanged,
                label = stringResource(R.string.sync_pairing_code_label),
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
                supportingText = stringResource(R.string.sync_pairing_code_hint),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { viewModel.pairWithServer() },
                enabled = !sync.busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.sync_pair_button))
            }
        } else {
            Text(
                text = stringResource(R.string.sync_paired_status),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
            sync.pairedServerId?.takeIf { it.isNotBlank() }?.let { serverId ->
                Text(
                    text = stringResource(R.string.sync_server_identity, serverId.take(8)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = { viewModel.showPairingCodeForNewDevice() },
                enabled = !sync.busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.sync_show_pairing_code))
            }
            val sharedCode = sync.sharedPairingCode
            if (!sharedCode.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.sync_pairing_code_share_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = sharedCode,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                sync.sharedPairingCodeValidMinutes?.let { minutes ->
                    Text(
                        text = stringResource(R.string.sync_pairing_code_validity, minutes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            OutlinedButton(
                onClick = { confirmForget = true },
                enabled = !sync.busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.sync_forget_server))
            }
        }
        Text(
            text = sync.statusText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
            text = stringResource(R.string.sync_wifi_section),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = if (sync.trustedWifiSummary.isBlank()) {
                stringResource(R.string.sync_wifi_none)
            } else {
                stringResource(R.string.sync_trusted_wifi_label, sync.trustedWifiSummary)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (sync.needsWifiPermission) {
            Text(
                text = stringResource(R.string.sync_wifi_permission_needed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = { permissionLauncher.launch(wifiManager.requiredPermissions()) },
                enabled = !sync.busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.sync_wifi_grant_permission))
            }
        } else if (!sync.locationEnabled) {
            Text(
                text = stringResource(R.string.sync_wifi_location_needed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedButton(
            onClick = {
                if (sync.needsWifiPermission) {
                    permissionLauncher.launch(wifiManager.requiredPermissions())
                } else {
                    viewModel.addCurrentWifi()
                }
            },
            enabled = !sync.busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.sync_wifi_add_current))
        }

        FilledTonalButton(
            onClick = { viewModel.syncNow() },
            enabled = sync.paired && !sync.busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.sync_sync_now))
        }

        if (sync.conflicts.isNotEmpty()) {
            Text(
                text = stringResource(R.string.sync_conflicts_title) +
                    " (${sync.conflicts.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            for (item in sync.conflicts) {
                OutlinedButton(
                    onClick = { selectedConflict = item },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = conflictTitle(item),
                        maxLines = 2
                    )
                }
            }
        }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text(stringResource(R.string.sync_forget_title)) },
            text = { Text(stringResource(R.string.sync_forget_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmForget = false
                        viewModel.forgetServer()
                    },
                    enabled = !sync.busy
                ) {
                    Text(stringResource(R.string.sync_forget_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmForget = false },
                    enabled = !sync.busy
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
    if (sync.pairPromptVisible && sync.pendingPairingMode != null) {
        PairConfirmationDialog(sync = sync, viewModel = viewModel)
    }
    selectedConflict?.let { item ->
        ConflictDialog(item = item, viewModel = viewModel, onDismiss = { selectedConflict = null })
    }
}

@Composable
private fun conflictTitle(item: SyncConflictItem): String {
    val entity = stringResource(entityLabelRes(item.entityType))
    val detail = if (item.message.isNotBlank()) item.message else stringResource(kindLabelRes(item.kind))
    return "$entity · $detail"
}

@Composable
fun PairConfirmationDialog(sync: SyncUiState, viewModel: SalaryViewModel) {
    val join = sync.pendingPairingMode == SalaryViewModel.PAIR_MODE_JOIN
    AlertDialog(
        onDismissRequest = { viewModel.cancelPairPrompt() },
        title = {
            Text(
                stringResource(
                    if (join) R.string.sync_join_prompt_title else R.string.sync_reference_prompt_title
                )
            )
        },
        text = {
            Text(
                stringResource(
                    if (join) R.string.sync_join_prompt_message else R.string.sync_reference_prompt_message
                )
            )
        },
        confirmButton = {
            Button(
                onClick = { viewModel.confirmPairPrompt() },
                enabled = !sync.busy
            ) {
                Text(
                    stringResource(
                        if (join) R.string.sync_confirm_join else R.string.sync_confirm_upload
                    )
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = { viewModel.cancelPairPrompt() },
                enabled = !sync.busy
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
fun ConflictDialog(
    item: SyncConflictItem,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    val local = remember(item.localPayloadJson) {
        try {
            JSONObject(item.localPayloadJson)
        } catch (e: Exception) {
            JSONObject()
        }
    }
    val server = remember(item.serverRowJson) {
        item.serverRowJson?.let {
            try {
                JSONObject(it)
            } catch (e: Exception) {
                null
            }
        }
    }
    val fields = remember(item, local, server) {
        val result = ArrayList<String>()
        if (item.conflictingFields.isNotEmpty() && "*" !in item.conflictingFields) {
            result.addAll(item.conflictingFields)
        } else {
            for (key in local.keys()) {
                if (key !in IGNORED_CONFLICT_FIELDS && key !in result) result.add(key)
            }
            if (server != null) {
                for (key in server.keys()) {
                    if (key !in IGNORED_CONFLICT_FIELDS && key !in result) result.add(key)
                }
            }
        }
        result.filter { it !in IGNORED_CONFLICT_FIELDS }.take(8)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sync_conflict_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(entityLabelRes(item.entityType)) + " · " +
                        stringResource(kindLabelRes(item.kind)),
                    style = MaterialTheme.typography.titleSmall
                )
                if (item.message.isNotBlank()) {
                    Text(item.message, style = MaterialTheme.typography.bodySmall)
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.sync_conflict_local),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.sync_conflict_other),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                }
                for (field in fields) {
                    val localValue = if (local.has(field)) local.opt(field) else null
                    val serverValue = server?.opt(field)
                    val localText = if (item.operation == "delete" && local.length() == 0) {
                        stringResource(R.string.sync_conflict_deleted)
                    } else {
                        displayFieldValue(field, localValue, local, item.entityType)
                    }
                    val serverText = if (server == null) {
                        if (item.serverDeleted) stringResource(R.string.sync_conflict_deleted) else "—"
                    } else {
                        displayFieldValue(field, serverValue, server, item.entityType)
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = fieldLabelRes(field)?.let { stringResource(it) } ?: field,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(localText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(serverText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    viewModel.resolveConflict(item, keepLocal = true)
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.sync_conflict_keep_local))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    viewModel.resolveConflict(item, keepLocal = false)
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.sync_conflict_keep_remote))
            }
        }
    )
}

@Composable
private fun displayFieldValue(field: String, value: Any?, row: JSONObject, entityType: String): String {
    if (value == null || value == JSONObject.NULL) return "—"
    return when {
        field.endsWith("_cents") && value is Number -> formatCents(value.toLong())
        field == "status" -> when (value.toString()) {
            "RECEIVED" -> stringResource(R.string.sync_conflict_status_received)
            "UNPAID" -> stringResource(R.string.sync_conflict_status_unpaid)
            "PLANNED" -> stringResource(R.string.sync_conflict_status_planned)
            "WORKED" -> stringResource(R.string.sync_conflict_status_worked)
            "CANCELLED" -> stringResource(R.string.sync_conflict_status_cancelled)
            else -> value.toString()
        }
        field == "work_mode" -> workModeLabel(value.toString())
        field == "received_date" || field == "due_date" || field == "nominal_date" || field == "work_date" ||
            field == "absence_date" -> {
            try {
                formatDate(value.toString())
            } catch (e: Exception) {
                value.toString()
            }
        }
        field == "enabled" -> if (value.toString() == "1") "Sim" else "Não"
        field == "day_ids" && value is JSONArray -> "${value.length()} dia(s)"
        field == "reminder_hour" && row.has("reminder_minute") ->
            "%02d:%02d".format(value.toString().toIntOrNull() ?: 0, row.optInt("reminder_minute", 0))
        field == "reminder_minute" -> "%02d".format(value.toString().toIntOrNull() ?: 0)
        field == "presence" && entityType == "absence" -> value.toString()
        else -> value.toString()
    }
}

private val IGNORED_CONFLICT_FIELDS = setOf(
    "id", "revision", "created_at", "updated_at", "blob_state", "employee_id",
    "installment_id", "daily_payment_id", "relative_path", "size_bytes", "content_sha256"
)

private fun entityLabelRes(type: String): Int = when (type) {
    "employee" -> R.string.sync_conflict_entity_employee
    "installment" -> R.string.sync_conflict_entity_installment
    "absence" -> R.string.sync_conflict_entity_absence
    "daily_work_day" -> R.string.sync_conflict_entity_daily_work_day
    "daily_payment" -> R.string.sync_conflict_entity_daily_payment
    "receipt" -> R.string.sync_conflict_entity_receipt
    "reminder" -> R.string.sync_conflict_entity_reminder
    else -> R.string.sync_title
}

private fun kindLabelRes(kind: String): Int = when (kind) {
    "overlap" -> R.string.sync_conflict_kind_overlap
    "rule", "rejected" -> R.string.sync_conflict_kind_rule
    "missing" -> R.string.sync_conflict_kind_missing
    "duplicate" -> R.string.sync_conflict_kind_duplicate
    else -> R.string.sync_conflict_kind_overlap
}

private fun fieldLabelRes(field: String): Int? = when (field) {
    "person_name" -> R.string.sync_conflict_field_person_name
    "first_expected_cents" -> R.string.sync_conflict_field_first_expected_cents
    "second_expected_cents" -> R.string.sync_conflict_field_second_expected_cents
    "transport_daily_cents" -> R.string.sync_conflict_field_transport_daily_cents
    "daily_rate_cents" -> R.string.sync_conflict_field_daily_rate_cents
    "reminder_hour" -> R.string.sync_conflict_field_reminder_hour
    "reminder_minute" -> R.string.sync_conflict_field_reminder_minute
    "work_mode" -> R.string.sync_conflict_field_work_mode
    "status" -> R.string.sync_conflict_field_status
    "actual_cents" -> R.string.sync_conflict_field_actual_cents
    "received_date" -> R.string.sync_conflict_field_received_date
    "expected_cents" -> R.string.sync_conflict_field_expected_cents
    "due_date" -> R.string.sync_conflict_field_due_date
    "work_date" -> R.string.sync_conflict_field_work_date
    "enabled" -> R.string.sync_conflict_field_enabled
    "trigger_at" -> R.string.sync_conflict_field_trigger_at
    "day_ids" -> R.string.sync_conflict_field_day_ids
    "presence" -> R.string.sync_conflict_field_presence
    else -> null
}
