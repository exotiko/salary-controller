package br.com.salarycontroller.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.salarycontroller.R
import br.com.salarycontroller.data.SalaryProfile
import br.com.salarycontroller.data.WorkMode
import br.com.salarycontroller.ui.SalaryUiState
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.components.ConfirmDialog
import br.com.salarycontroller.ui.workModeLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FuncionariosScreen(
    state: SalaryUiState,
    viewModel: SalaryViewModel,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    val activeProfile = state.profile
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var confirmRemoveCurrent by rememberSaveable { mutableStateOf(false) }
    val addEmployeeLabel = stringResource(R.string.employee_add)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.employees_title)) },
                actions = {
                    if (activeProfile != null) {
                        IconButton(onClick = { confirmRemoveCurrent = true }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.employee_remove_current)
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAddSheet = true },
                modifier = Modifier.semantics { contentDescription = addEmployeeLabel },
                icon = { Icon(imageVector = Icons.Filled.Add, contentDescription = null) },
                text = { Text(addEmployeeLabel) }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.employees, key = { it.id }) { employee ->
                EmployeeRowCard(
                    employee = employee,
                    current = employee.id == activeProfile?.id,
                    onClick = {
                        viewModel.setActiveEmployee(employee.id).onFailure { error ->
                            viewModel.postMessage(error.message ?: context.getString(R.string.generic_error))
                        }
                    },
                    modifier = Modifier.animateItem()
                )
            }
        }
    }

    if (showAddSheet) {
        val blank = SalaryProfile(
            "", 0L, 0L, 0L, 9, 0, "manaus-2027", 1, WorkMode.MONTHLY, 0L, ""
        )
        ProfileSheet(
            profile = blank,
            isNew = true,
            viewModel = viewModel,
            onDismiss = { showAddSheet = false }
        )
    }
    if (confirmRemoveCurrent && activeProfile != null) {
        val name = activeProfile.personName.ifBlank { stringResource(R.string.employee_default_name) }
        ConfirmDialog(
            title = stringResource(R.string.employee_remove_title),
            message = stringResource(R.string.employee_remove_message, name),
            confirmLabel = stringResource(R.string.employee_remove_confirm),
            onConfirm = {
                viewModel.deleteEmployee(activeProfile.id).onFailure { error ->
                    viewModel.postMessage(error.message ?: context.getString(R.string.generic_error))
                }
                confirmRemoveCurrent = false
            },
            onDismiss = { confirmRemoveCurrent = false },
            destructive = true
        )
    }
}

@Composable
private fun EmployeeRowCard(
    employee: SalaryProfile,
    current: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val name = employee.personName.ifBlank { stringResource(R.string.employee_default_name) }
    val borderColor = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = if (current) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = workModeLabel(employee.workMode),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    if (current) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.employee_current_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
            if (current) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.employee_current_badge),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
