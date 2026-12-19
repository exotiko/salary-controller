package br.com.salarycontroller.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import br.com.salarycontroller.R
import br.com.salarycontroller.data.WorkMode
import br.com.salarycontroller.ui.screens.AjustesScreen
import br.com.salarycontroller.ui.screens.FuncionariosScreen
import br.com.salarycontroller.ui.screens.PagamentosScreen
import kotlinx.coroutines.flow.collectLatest

enum class AppDestination(
    val route: String,
    @param:StringRes val labelRes: Int,
    val icon: ImageVector
) {
    PAGAMENTOS("pagamentos", R.string.nav_pagamentos, Icons.AutoMirrored.Filled.List),
    FUNCIONARIOS("funcionarios", R.string.nav_funcionarios, Icons.Filled.Person),
    AJUSTES("ajustes", R.string.nav_ajustes, Icons.Filled.Settings)
}

@Composable
fun SalaryApp(viewModel: SalaryViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppDestination.PAGAMENTOS.route
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.messages.collectLatest { message ->
            snackbarHostState.showSnackbar(message)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.installerEvents.collect { intent ->
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                viewModel.postMessage(context.getString(R.string.update_installer_unavailable))
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onNotificationPermissionResult(granted)
    }
    val requestNotificationPermission: (Boolean) -> Unit = { explicit ->
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val activity = context.findActivity()
            if (explicit || activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    LaunchedEffect(Unit) {
        if (WorkMode.MONTHLY == state.profile?.workMode) {
            requestNotificationPermission(false)
        }
    }

    val navigateTo: (AppDestination) -> Unit = { destination ->
        if (currentRoute != destination.route) {
            navController.navigate(destination.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    if (state.fatalError != null) {
        FatalErrorDialog(message = state.fatalError!!)
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            AppDestination.entries.forEach { destination ->
                item(
                    selected = currentRoute == destination.route,
                    onClick = { navigateTo(destination) },
                    icon = { Icon(destination.icon, contentDescription = null) },
                    label = { Text(stringResource(destination.labelRes)) }
                )
            }
        }
    ) {
        NavHost(
            navController = navController,
            startDestination = AppDestination.PAGAMENTOS.route
        ) {
            composable(AppDestination.PAGAMENTOS.route) {
                PagamentosScreen(
                    state = state,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                    onNavigateToEmployees = { navigateTo(AppDestination.FUNCIONARIOS) }
                )
            }
            composable(AppDestination.FUNCIONARIOS.route) {
                FuncionariosScreen(
                    state = state,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState
                )
            }
            composable(AppDestination.AJUSTES.route) {
                AjustesScreen(
                    state = state,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                    requestNotificationPermission = requestNotificationPermission
                )
            }
        }
    }
}

@Composable
private fun FatalErrorDialog(message: String) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.error_title)) },
        text = { Text(message) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {}) {
                Text(stringResource(R.string.ok))
            }
        }
    )
}
