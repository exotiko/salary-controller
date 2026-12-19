package br.com.salarycontroller

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import br.com.salarycontroller.ui.SalaryApp
import br.com.salarycontroller.ui.SalaryControllerTheme
import java.util.Locale

/**
 * Thin Compose host for the Material 3 salary controller UI.
 */
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val locale = Locale.forLanguageTag("pt-BR")
        Locale.setDefault(locale)
        val configuration = Configuration(newBase.resources.configuration)
        configuration.setLocales(LocaleList(locale))
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SalaryControllerTheme {
                SalaryApp()
            }
        }
    }
}
