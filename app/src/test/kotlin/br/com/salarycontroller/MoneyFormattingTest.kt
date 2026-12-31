package br.com.salarycontroller

import br.com.salarycontroller.ui.formatCentsForLocale
import br.com.salarycontroller.ui.formatMoneyDigits
import br.com.salarycontroller.ui.moneyDigitsFromCents
import br.com.salarycontroller.ui.normalizeMoneyDigits
import br.com.salarycontroller.ui.parseCents
import br.com.salarycontroller.ui.parseDateInput
import br.com.salarycontroller.ui.parseMoneyDigits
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
    fun formatsMoneyInputDigitsAsBrazilianReais() {
        assertEquals("0,00", formatMoneyDigits("0"))
        assertEquals("0,01", formatMoneyDigits("1"))
        assertEquals("0,12", formatMoneyDigits("12"))
        assertEquals("1,23", formatMoneyDigits("123"))
        assertEquals("1.234,56", formatMoneyDigits("123456"))
        assertEquals("1.234,56", formatMoneyDigits("00123456"))
    }

    @Test
    fun normalizesDigitsForCurrencyInput() {
        assertEquals("0", normalizeMoneyDigits(""))
        assertEquals("0", normalizeMoneyDigits("abc"))
        assertEquals("0", normalizeMoneyDigits("000"))
        assertEquals("123456", normalizeMoneyDigits("1.234,56"))
        assertEquals("1234567890123", normalizeMoneyDigits("12345678901234567"))
    }

    @Test
    fun convertsBetweenMoneyDigitsAndCents() {
        assertEquals("0", moneyDigitsFromCents(0L))
        assertEquals("123456", moneyDigitsFromCents(123456L))
        assertEquals(0L, parseMoneyDigits("0"))
        assertEquals(123456L, parseMoneyDigits("123.456"))
        assertEquals(1234567890123L, parseMoneyDigits("1.234.567.890.123"))
        assertEquals(0L, parseMoneyDigits("abc"))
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
