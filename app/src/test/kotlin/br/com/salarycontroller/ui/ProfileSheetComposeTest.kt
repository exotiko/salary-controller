package br.com.salarycontroller.ui

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import br.com.salarycontroller.R
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.data.WorkMode
import br.com.salarycontroller.ui.screens.AjustesScreen
import br.com.salarycontroller.ui.screens.ProfileSheet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileSheetComposeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
    }

    @After
    fun tearDown() {
        app.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        app.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun seedProfile(workMode: String = WorkMode.MONTHLY, dailyRateCents: Long = 12000L) {
        val repository = SalaryRepository(app)
        try {
            repository.saveProfile("Ana", 10000L, 20000L, 1000L, 8, 30, workMode, dailyRateCents)
        } finally {
            repository.close()
        }
    }

    private fun readProfile(): br.com.salarycontroller.data.SalaryProfile {
        val repository = SalaryRepository(app)
        try {
            return repository.getProfile()
        } finally {
            repository.close()
        }
    }

    @Test
    fun profileSheetShowsOnlyFieldsForActiveMode() {
        seedProfile()
        val viewModel = SalaryViewModel(app, SavedStateHandle())
        val profile = viewModel.uiState.value.profile!!

        composeRule.setContent {
            SalaryControllerTheme {
                ProfileSheet(profile = profile, isNew = false, viewModel = viewModel, onDismiss = {})
            }
        }

        composeRule.onNodeWithText(app.getString(R.string.profile_first_label)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.profile_second_label)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.profile_transport_monthly_label)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.profile_reminder_time_label)).assertExists()
        composeRule.onAllNodesWithText(app.getString(R.string.profile_daily_rate_label)).assertCountEquals(0)
        composeRule.onAllNodesWithText(app.getString(R.string.profile_transport_daily_label)).assertCountEquals(0)

        composeRule.onNodeWithText(app.getString(R.string.work_mode_daily)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(app.getString(R.string.profile_daily_rate_label)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.profile_transport_daily_label)).assertExists()
        composeRule.onAllNodesWithText(app.getString(R.string.profile_first_label)).assertCountEquals(0)
        composeRule.onAllNodesWithText(app.getString(R.string.profile_second_label)).assertCountEquals(0)
        composeRule.onAllNodesWithText(app.getString(R.string.profile_transport_monthly_label)).assertCountEquals(0)
        composeRule.onAllNodesWithText(app.getString(R.string.profile_reminder_time_label)).assertCountEquals(0)
    }

    @Test
    fun savingDailyModePreservesStoredMonthlyValues() {
        seedProfile(WorkMode.MONTHLY, 12000L)
        val viewModel = SalaryViewModel(app, SavedStateHandle())
        val profile = viewModel.uiState.value.profile!!

        composeRule.setContent {
            SalaryControllerTheme {
                ProfileSheet(profile = profile, isNew = false, viewModel = viewModel, onDismiss = {})
            }
        }

        composeRule.onNodeWithText(app.getString(R.string.work_mode_daily)).performClick()
        composeRule.waitForIdle()
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[1].performTextReplacement("15000")
        fields[2].performTextReplacement("2000")
        composeRule.onNodeWithText(app.getString(R.string.save)).performClick()
        composeRule.waitForIdle()

        val saved = readProfile()
        assertEquals(WorkMode.DAILY, saved.workMode)
        assertEquals(15000L, saved.dailyRateCents)
        assertEquals(2000L, saved.transportDailyCents)
        assertEquals(10000L, saved.firstExpectedCents)
        assertEquals(20000L, saved.secondExpectedCents)
        assertEquals(8, saved.reminderHour)
        assertEquals(30, saved.reminderMinute)
    }

    @Test
    fun dailySettingsSummaryHidesReminderTime() {
        seedProfile(WorkMode.DAILY, 12000L)
        val viewModel = SalaryViewModel(app, SavedStateHandle())

        composeRule.setContent {
            SalaryControllerTheme {
                val state by viewModel.uiState.collectAsState()
                AjustesScreen(
                    state = state,
                    viewModel = viewModel,
                    snackbarHostState = remember { SnackbarHostState() },
                    requestNotificationPermission = {}
                )
            }
        }

        composeRule.onAllNodesWithText("Lembrete às", substring = true).assertCountEquals(0)
        composeRule.onNodeWithText(
            app.getString(
                R.string.profile_summary_daily,
                formatCents(12000L),
                formatCents(1000L)
            )
        ).assertIsDisplayed()
    }
}
