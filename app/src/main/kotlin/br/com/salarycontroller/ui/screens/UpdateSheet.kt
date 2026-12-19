package br.com.salarycontroller.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import br.com.salarycontroller.R
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.UpdateUiState
import br.com.salarycontroller.ui.components.FormSheet
import br.com.salarycontroller.ui.components.SheetTextField

@Composable
fun UpdateSheet(
    update: UpdateUiState,
    viewModel: SalaryViewModel,
    onDismiss: () -> Unit
) {
    FormSheet(
        title = stringResource(R.string.update_title),
        onDismissRequest = onDismiss,
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    ) {
        SheetTextField(
            value = update.serverUrlInput,
            onValueChange = viewModel::updateServerUrlInputChanged,
            label = stringResource(R.string.update_server_label),
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = update.statusText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            onClick = { viewModel.saveUpdateAddress() },
            enabled = !update.busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.update_save_address))
        }
        Button(
            onClick = { viewModel.checkForUpdate() },
            enabled = !update.busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.update_check))
        }
        if (update.installVisible) {
            FilledTonalButton(
                onClick = { viewModel.installUpdate() },
                enabled = !update.busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.update_download_install))
            }
        }
    }
}
