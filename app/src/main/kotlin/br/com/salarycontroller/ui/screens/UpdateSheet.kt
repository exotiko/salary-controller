package br.com.salarycontroller.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import br.com.salarycontroller.R
import br.com.salarycontroller.updates.AppVersion
import br.com.salarycontroller.ui.SalaryViewModel
import br.com.salarycontroller.ui.UpdateUiState
import br.com.salarycontroller.ui.components.FormSheet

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
        val context = LocalContext.current
        Text(
            text = stringResource(
                R.string.update_installed_version,
                AppVersion.versionName(context),
                AppVersion.versionCode(context)
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = update.statusText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
