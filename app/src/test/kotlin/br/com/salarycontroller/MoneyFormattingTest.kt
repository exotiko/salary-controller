package br.com.salarycontroller

import br.com.salarycontroller.ui.formatCentsForLocale
import br.com.salarycontroller.ui.parseCents
import br.com.salarycontroller.ui.parseDateInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class MoneyFormattingTest {
    @Test
    fun parsesBrazilianCurrencyAndGroupingSeparators() {
        assertEquals(123456L, parseCents("1.234,56"))
        assertEquals(123450L, parseCents("R$ 1.234,5"))
        assertEquals(12L, parseCents("0,12"))
        assertEquals(123456L, parseCents("1234.56"))
    }

    @Test
    fun formatsBrazilianCurrencyWithCommaDecimals() {
        val value = formatCentsForLocale(123456L)
        assertEquals("R$1.234,56", value.replace(Regex("[\\s\\u00A0\\u202F]"), ""))
    }

    @Test
    fun rejectsEmptyAndInvalidCurrency() {
        val empty = assertThrows(IllegalArgumentException::class.java) { parseCents("") }
        assertEquals("Informe um valor.", empty.message)
        val invalid = assertThrows(IllegalArgumentException::class.java) { parseCents("abc") }
        assertEquals("Valor inválido.", invalid.message)
        val negative = assertThrows(IllegalArgumentException::class.java) { parseCents("-1,00") }
        assertEquals("O valor não pode ser negativo.", negative.message)
    }

    @Test
    fun parsesBrazilianReceiptDateStrictly() {
        assertEquals(LocalDate.of(2027, 1, 15), parseDateInput("15/01/2027"))
        val invalidDay = assertThrows(IllegalArgumentException::class.java) { parseDateInput("31/02/2027") }
        assertEquals("Data inválida. Use dd/mm/aaaa.", invalidDay.message)
        assertThrows(IllegalArgumentException::class.java) { parseDateInput("15-01-2027") }
        val empty = assertThrows(IllegalArgumentException::class.java) { parseDateInput("") }
        assertEquals("Informe a data do recebimento.", empty.message)
    }
}
