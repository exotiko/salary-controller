package br.com.salarycontroller.calendar

import android.content.Context
import br.com.salarycontroller.R
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.util.Collections

/** Salary-date calculations against the user's selected Manaus 2027 list. */
class CalendarEngine private constructor(excludedDates: Map<LocalDate, String>) {
    val excludedDates: Map<LocalDate, String> = Collections.unmodifiableMap(HashMap(excludedDates))

    fun evaluate(date: LocalDate): BusinessDayResult {
        if (date.year != COVERAGE_YEAR) return BusinessDayResult.outsideCoverage(date)
        val listedName = excludedDates[date]
        if (listedName != null) return BusinessDayResult.nonBusiness(date, listedName)
        val weekday = date.dayOfWeek
        if (weekday == DayOfWeek.SATURDAY || weekday == DayOfWeek.SUNDAY) {
            return BusinessDayResult.nonBusiness(date, "Weekend")
        }
        return BusinessDayResult.business(date)
    }

    @Throws(OutsideCalendarCoverageException::class)
    fun previousBusinessDay(nominalDate: LocalDate): LocalDate {
        if (nominalDate.year != COVERAGE_YEAR) throw OutsideCalendarCoverageException(nominalDate.year)
        var candidate = nominalDate
        while (candidate.year == COVERAGE_YEAR) {
            if (evaluate(candidate).isBusinessDay) return candidate
            candidate = candidate.minusDays(1)
        }
        throw OutsideCalendarCoverageException(nominalDate.year)
    }

    @Throws(OutsideCalendarCoverageException::class)
    fun dueDate(year: Int, month: Int, installmentNumber: Int): LocalDate {
        if (year != COVERAGE_YEAR) throw OutsideCalendarCoverageException(year)
        return previousBusinessDay(nominalInstallmentDate(year, month, installmentNumber))
    }

    @Throws(OutsideCalendarCoverageException::class)
    fun nominalDate(year: Int, month: Int, installmentNumber: Int): LocalDate {
        if (year != COVERAGE_YEAR) throw OutsideCalendarCoverageException(year)
        return nominalInstallmentDate(year, month, installmentNumber)
    }

    class BusinessDayResult private constructor(
        val date: LocalDate,
        val businessDay: Boolean?,
        val reason: String
    ) {
        val isBusinessDay: Boolean get() = businessDay == true

        companion object {
            internal fun business(date: LocalDate) = BusinessDayResult(date, true, "")
            internal fun nonBusiness(date: LocalDate, reason: String) = BusinessDayResult(date, false, reason)
            internal fun outsideCoverage(date: LocalDate) =
                BusinessDayResult(date, null, "No selected calendar data for this year.")
        }
    }

    class OutsideCalendarCoverageException(year: Int) :
        IllegalArgumentException("A calendar must be selected for $year before calculating salary dates.")

    companion object {
        const val ZONE_ID = "America/Manaus"
        const val COVERAGE_YEAR = 2027

        @JvmStatic
        @Throws(Exception::class)
        fun fromJson(json: String): CalendarEngine {
            val root = JSONObject(json)
            if ("manaus-2027" != root.getString("datasetId")) {
                throw IllegalArgumentException("Unexpected calendar dataset.")
            }
            val coverage = root.getJSONObject("coverage")
            if (coverage.getInt("year") != COVERAGE_YEAR
                || "2027-01-01" != coverage.getString("start")
                || "2027-12-31" != coverage.getString("end")
            ) {
                throw IllegalArgumentException("The selected calendar must cover 2027 only.")
            }
            val entries = root.getJSONArray("entries")
            val dates = HashMap<LocalDate, String>()
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val date = LocalDate.parse(entry.getString("date"))
                if (date.year != COVERAGE_YEAR) {
                    throw IllegalArgumentException("Calendar entry outside 2027: $date")
                }
                if ("exclude_if_selected" != entry.getString("businessDayEffect")) {
                    throw IllegalArgumentException("Unsupported calendar rule for $date")
                }
                val name = entry.getString("name")
                dates.merge(date, name) { left, right -> "$left · $right" }
            }
            if (dates.isEmpty()) throw IllegalArgumentException("Selected calendar contains no excluded dates.")
            return CalendarEngine(dates)
        }

        @JvmStatic
        @Throws(Exception::class)
        fun load(context: Context): CalendarEngine {
            val bytes = context.resources.openRawResource(R.raw.manaus_2027).use { input -> input.readBytes() }
            return fromJson(String(bytes, Charsets.UTF_8))
        }

        @JvmStatic
        fun nominalInstallmentDate(year: Int, month: Int, installmentNumber: Int): LocalDate {
            if (installmentNumber != 1 && installmentNumber != 2) {
                throw IllegalArgumentException("Installment number must be 1 or 2.")
            }
            val yearMonth = YearMonth.of(year, month)
            val nominalDay = when {
                installmentNumber == 1 -> 15
                month == 2 -> yearMonth.lengthOfMonth()
                else -> 30
            }
            return yearMonth.atDay(nominalDay)
        }

        @JvmStatic
        fun initialCoverageMonth(currentYear: Int, currentMonth: Int): YearMonth {
            if (currentMonth < 1 || currentMonth > 12) throw IllegalArgumentException("Month must be 1..12.")
            if (currentYear < COVERAGE_YEAR) return YearMonth.of(COVERAGE_YEAR, Month.JANUARY)
            if (currentYear > COVERAGE_YEAR) return YearMonth.of(COVERAGE_YEAR, Month.DECEMBER)
            return YearMonth.of(currentYear, currentMonth)
        }
    }
}
