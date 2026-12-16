package br.com.salarycontroller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class MoneyFormattingTest {
    @Test
    fun parsesBrazilianCurrencyAndGroupingSeparators() {
        assertEquals(123456L, MainActivity.parseCents("1.234,56"))
        assertEquals(123450L, MainActivity.parseCents("R$ 1.234,5"))
        assertEquals(12L, MainActivity.parseCents("0,12"))
        assertEquals(123456L, MainActivity.parseCents("1234.56"))
    }

    @Test
    fun formatsBrazilianCurrencyWithCommaDecimals() {
        val value = MainActivity.formatCentsForLocale(123456L)
        assertEquals("R$1.234,56", value.replace(Regex("[\\s\\u00A0\\u202F]"), ""))
    }

    @Test
    fun rejectsEmptyAndInvalidCurrency() {
        assertThrows(IllegalArgumentException::class.java) { MainActivity.parseCents("") }
        assertThrows(IllegalArgumentException::class.java) { MainActivity.parseCents("abc") }
        assertThrows(IllegalArgumentException::class.java) { MainActivity.parseCents("-1,00") }
    }

    @Test
    fun parsesBrazilianReceiptDateStrictly() {
        assertEquals(LocalDate.of(2027, 1, 15), MainActivity.parseDateInput("15/01/2027"))
        assertThrows(IllegalArgumentException::class.java) { MainActivity.parseDateInput("31/02/2027") }
        assertThrows(IllegalArgumentException::class.java) { MainActivity.parseDateInput("15-01-2027") }
        assertThrows(IllegalArgumentException::class.java) { MainActivity.parseDateInput("") }
    }
}
