package br.com.salarycontroller.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import br.com.salarycontroller.ui.components.MoneyField
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoneyFieldTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun formatsDigitsAndIgnoresNonDigits() {
        composeRule.setContent {
            var digits by remember { mutableStateOf("0") }
            MoneyField(
                digits = digits,
                onDigitsChange = { digits = it },
                label = "Valor",
                modifier = Modifier.testTag("money")
            )
        }

        composeRule.onNodeWithTag("money").performTextReplacement("abc1234x")
        composeRule.onNodeWithTag("money").assertTextContains("12,34")

        composeRule.onNodeWithTag("money").performTextReplacement("123456")
        composeRule.onNodeWithTag("money").assertTextContains("1.234,56")

        composeRule.onNodeWithText("R$", useUnmergedTree = true).assertExists()
    }
}
