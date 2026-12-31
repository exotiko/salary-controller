package br.com.salarycontroller.ui

import br.com.salarycontroller.calendar.CalendarEngine
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", PT_BR)
val DATE_PARSE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu", PT_BR)
    .withResolverStyle(ResolverStyle.STRICT)
val DAY_MONTH_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM", PT_BR)
val MONTH_YEAR_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/yyyy", PT_BR)
val MONTH_LONG_YEAR_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", PT_BR)
val WEEKDAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", PT_BR)
val SLIP_MONTH_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy", PT_BR)
val MONTH_NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", PT_BR)
val ABSENCE_DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE dd/MM", PT_BR)
val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", PT_BR)

fun parseCents(input: String): Long {
    var normalized = input.trim().replace("R$", "").replace(Regex("[\\s\\u00A0\\u202F]"), "")
    if (normalized.isEmpty()) throw IllegalArgumentException("Informe um valor.")
    if (normalized.startsWith("-")) throw IllegalArgumentException("O valor não pode ser negativo.")
    if (normalized.contains(",")) normalized = normalized.replace(".", "").replace(',', '.')
    try {
        return BigDecimal(normalized).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
    } catch (e: Exception) {
        throw IllegalArgumentException("Valor inválido.")
    }
}

fun formatCentsForLocale(cents: Long): String {
    val format = NumberFormat.getCurrencyInstance(PT_BR)
    format.setMinimumFractionDigits(2)
    format.setMaximumFractionDigits(2)
    return format.format(BigDecimal.valueOf(cents, 2))
}

fun formatCents(cents: Long?): String = formatCentsForLocale(cents ?: 0L)

const val MAX_MONEY_DIGITS = 13

fun normalizeMoneyDigits(input: String): String {
    val digits = input.filter { it in '0'..'9' }.trimStart('0')
    if (digits.isEmpty()) return "0"
    return digits.take(MAX_MONEY_DIGITS)
}

fun moneyDigitsFromCents(cents: Long): String =
    normalizeMoneyDigits((if (cents < 0L) 0L else cents).toString())

fun formatMoneyDigits(digits: String): String {
    val normalized = normalizeMoneyDigits(digits)
    val padded = normalized.padStart(3, '0')
    val whole = padded.dropLast(2).trimStart('0').ifEmpty { "0" }
    val fraction = padded.takeLast(2)
    val grouped = whole.reversed().chunked(3).joinToString(".").reversed()
    return "$grouped,$fraction"
}

fun parseMoneyDigits(digits: String): Long = normalizeMoneyDigits(digits).toLong()

fun parseDateInput(input: String?): LocalDate {
    val normalized = input?.trim() ?: ""
    if (normalized.isEmpty()) throw IllegalArgumentException("Informe a data do recebimento.")
    try {
        return LocalDate.parse(normalized, DATE_PARSE_FORMAT)
    } catch (e: DateTimeParseException) {
        throw IllegalArgumentException("Data inválida. Use dd/mm/aaaa.")
    }
}

fun formatDate(iso: String?): String {
    if (iso == null) return "—"
    return LocalDate.parse(iso).format(DATE_FORMAT)
}

fun formatMonthYear(month: YearMonth): String = month.format(MONTH_LONG_YEAR_FORMAT)

fun manausZone(): ZoneId = ZoneId.of(CalendarEngine.ZONE_ID)

fun manausToday(): LocalDate = LocalDate.now(manausZone())

fun initialCalendarMonth(): YearMonth {
    val today = YearMonth.now(manausZone())
    return CalendarEngine.initialCoverageMonth(today.year, today.monthValue)
}
