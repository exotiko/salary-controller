package br.com.salarycontroller.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import br.com.salarycontroller.R

/**
 * Hand-authored Material 3 fallback palettes seeded from the app's ember accent.
 * They cover every Material 3 color role so devices without dynamic color (API < 31)
 * and previews/tests without system dynamic color still render a complete theme.
 */
internal val EmberLightColorScheme = lightColorScheme(
    primary = Color(0xFF9A4318),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDBCA),
    onPrimaryContainer = Color(0xFF351000),
    inversePrimary = Color(0xFFFFB593),
    secondary = Color(0xFF6F5B51),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF8DED3),
    onSecondaryContainer = Color(0xFF281812),
    tertiary = Color(0xFF64633C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFECE9B7),
    onTertiaryContainer = Color(0xFF1E1D00),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFFF8F5),
    onBackground = Color(0xFF221A16),
    surface = Color(0xFFFFF8F5),
    onSurface = Color(0xFF221A16),
    surfaceVariant = Color(0xFFF4DED5),
    onSurfaceVariant = Color(0xFF52443D),
    surfaceTint = Color(0xFF9A4318),
    inverseSurface = Color(0xFF382E2A),
    inverseOnSurface = Color(0xFFFFEDE6),
    outline = Color(0xFF85736C),
    outlineVariant = Color(0xFFD7C2B9),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFF8F5),
    surfaceDim = Color(0xFFE7D7D0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF1EB),
    surfaceContainer = Color(0xFFFBEBE4),
    surfaceContainerHigh = Color(0xFFF5E5DF),
    surfaceContainerHighest = Color(0xFFEFE0D9)
)

internal val EmberDarkColorScheme = darkColorScheme(
    primary = Color(0xFFFFB593),
    onPrimary = Color(0xFF552100),
    primaryContainer = Color(0xFF7A350F),
    onPrimaryContainer = Color(0xFFFFDBCA),
    inversePrimary = Color(0xFF9A4318),
    secondary = Color(0xFFE5BEB0),
    onSecondary = Color(0xFF422B22),
    secondaryContainer = Color(0xFF5A4037),
    onSecondaryContainer = Color(0xFFFFDBCF),
    tertiary = Color(0xFFCFCC9B),
    onTertiary = Color(0xFF343316),
    tertiaryContainer = Color(0xFF4B4A2B),
    onTertiaryContainer = Color(0xFFECE9B7),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1A120E),
    onBackground = Color(0xFFF0DFD7),
    surface = Color(0xFF1A120E),
    onSurface = Color(0xFFF0DFD7),
    surfaceVariant = Color(0xFF52443D),
    onSurfaceVariant = Color(0xFFD7C2B9),
    surfaceTint = Color(0xFFFFB593),
    inverseSurface = Color(0xFFF0DFD7),
    inverseOnSurface = Color(0xFF382E2A),
    outline = Color(0xFF9F8D85),
    outlineVariant = Color(0xFF52443D),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF423631),
    surfaceDim = Color(0xFF1A120E),
    surfaceContainerLowest = Color(0xFF150D09),
    surfaceContainerLow = Color(0xFF231A16),
    surfaceContainer = Color(0xFF271E1A),
    surfaceContainerHigh = Color(0xFF322823),
    surfaceContainerHighest = Color(0xFF3D322D)
)

@Composable
fun SalaryControllerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> EmberDarkColorScheme
        else -> EmberLightColorScheme
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content
    )
}

@Preview(showBackground = true, name = "Fallback light")
@Composable
private fun ThemeFallbackLightPreview() {
    SalaryControllerTheme(darkTheme = false, dynamicColor = false) {
        ThemeSample()
    }
}

@Preview(showBackground = true, name = "Fallback dark")
@Composable
private fun ThemeFallbackDarkPreview() {
    SalaryControllerTheme(darkTheme = true, dynamicColor = false) {
        ThemeSample()
    }
}

@Composable
private fun ThemeSample() {
    Surface(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.app_title), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.calendar_selected),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = {}) { Text(stringResource(R.string.month_generate, "maio 2027")) }
            OutlinedButton(onClick = {}) { Text(stringResource(R.string.month_picker_open)) }
        }
    }
}
