package br.com.salarycontroller.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class ThemeContrastTest {
    private fun contrast(foreground: Color, background: Color): Double {
        val a = foreground.luminance().toDouble()
        val b = background.luminance().toDouble()
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    private fun assertLegiblePairs(scheme: androidx.compose.material3.ColorScheme, label: String) {
        assertTrue("$label primary text", contrast(scheme.onPrimary, scheme.primary) >= 4.5)
        assertTrue("$label primary container text", contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5)
        assertTrue("$label secondary text", contrast(scheme.onSecondary, scheme.secondary) >= 4.5)
        assertTrue(
            "$label secondary container text",
            contrast(scheme.onSecondaryContainer, scheme.secondaryContainer) >= 4.5
        )
        assertTrue("$label tertiary text", contrast(scheme.onTertiary, scheme.tertiary) >= 4.5)
        assertTrue(
            "$label tertiary container text",
            contrast(scheme.onTertiaryContainer, scheme.tertiaryContainer) >= 4.5
        )
        assertTrue("$label error text", contrast(scheme.onError, scheme.error) >= 4.5)
        assertTrue("$label error container text", contrast(scheme.onErrorContainer, scheme.errorContainer) >= 4.5)
        assertTrue("$label body text", contrast(scheme.onSurface, scheme.surface) >= 4.5)
        assertTrue("$label variant text", contrast(scheme.onSurfaceVariant, scheme.surfaceVariant) >= 4.5)
        assertTrue("$label outline", contrast(scheme.outline, scheme.surface) >= 3.0)
        assertTrue("$label inverse text", contrast(scheme.inverseOnSurface, scheme.inverseSurface) >= 4.5)
    }

    @Test
    fun fallbackLightPaletteMeetsContrastTargets() {
        assertLegiblePairs(EmberLightColorScheme, "light")
    }

    @Test
    fun fallbackDarkPaletteMeetsContrastTargets() {
        assertLegiblePairs(EmberDarkColorScheme, "dark")
    }
}
