package br.com.salarycontroller.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class InstallmentPlanner(private val calendar: CalendarEngine) {

    fun planMonth(
        year: Int,
        month: Int,
        firstExpectedCents: Long,
        secondExpectedCents: Long,
        transportDailyCents: Long,
        employeeId: String
    ): List<PlannedInstallment> {
        if (firstExpectedCents < 0 || secondExpectedCents < 0 || transportDailyCents < 0) {
            throw IllegalArgumentException("Amounts cannot be negative.")
        }
        if (employeeId.isBlank()) throw IllegalArgumentException("Invalid employee id.")
        val plans = ArrayList<PlannedInstallment>(2)
        addPlan(plans, employeeId, year, month, 1, firstExpectedCents, transportDailyCents)
        addPlan(plans, employeeId, year, month, 2, secondExpectedCents, transportDailyCents)
        return plans
    }

    private fun addPlan(
        plans: MutableList<PlannedInstallment>,
        employeeId: String,
        year: Int,
        month: Int,
        sequence: Int,
        expectedCents: Long,
        transportDailyCents: Long
    ) {
        val nominal = calendar.nominalDate(year, month, sequence)
        val due = calendar.dueDate(year, month, sequence)
        val periodStart = paymentPeriodStart(year, month, sequence)
        val periodBusinessDays = paymentPeriodBusinessDates(year, month, sequence).size
        val id = String.format(Locale.ROOT, "profile-%s-%04d-%02d-%d", employeeId, year, month, sequence)
        plans.add(
            PlannedInstallment(
                id, employeeId, year, month, sequence, nominal, due, expectedCents,
                CALENDAR_VERSION, "manaus-2027", periodStart, periodBusinessDays, transportDailyCents
            )
        )
    }

    /** Business days of the half-month period; weekday gaps outside coverage fail. */
    fun paymentPeriodBusinessDates(year: Int, month: Int, sequence: Int): List<LocalDate> {
        val start = paymentPeriodStart(year, month, sequence)
        val end = paymentPeriodEnd(year, month, sequence)
        val dates = ArrayList<LocalDate>(12)
        var day = start
        while (!day.isAfter(end)) {
            val weekday = day.dayOfWeek
            if (weekday != DayOfWeek.SATURDAY && weekday != DayOfWeek.SUNDAY) {
                val result = calendar.evaluate(day)
                if (result.businessDay == null) {
                    throw CalendarEngine.OutsideCalendarCoverageException(day.year)
                }
                if (result.isBusinessDay) dates.add(day)
            }
            day = day.plusDays(1)
        }
        return dates
    }

    class PlannedInstallment internal constructor(
        @JvmField val id: String,
        @JvmField val employeeId: String,
        @JvmField val year: Int,
        @JvmField val month: Int,
        @JvmField val sequence: Int,
        @JvmField val nominalDate: LocalDate,
        @JvmField val dueDate: LocalDate,
        @JvmField val expectedCents: Long,
        @JvmField val calendarVersion: Int,
        @JvmField val calendarDatasetId: String,
        periodStartDate: LocalDate,
        @JvmField val transportWeekBusinessDays: Int,
        @JvmField val transportDailyCents: Long
    ) {
        /** First day of the half-month transport period (legacy column name: transport_week_start). */
        @JvmField val transportWeekStart: String = periodStartDate.toString()
    }

    companion object {
        /** Dataset version of the bundled manaus-2027 calendar (see calendar/manaus-2027.json). */
        const val CALENDAR_VERSION = 1

        @JvmStatic
        fun paymentPeriodStart(year: Int, month: Int, sequence: Int): LocalDate {
            require(sequence == 1 || sequence == 2) { "Installment number must be 1 or 2." }
            val yearMonth = YearMonth.of(year, month)
            return yearMonth.atDay(if (sequence == 1) 1 else 16)
        }

        @JvmStatic
        fun paymentPeriodEnd(year: Int, month: Int, sequence: Int): LocalDate {
            require(sequence == 1 || sequence == 2) { "Installment number must be 1 or 2." }
            val yearMonth = YearMonth.of(year, month)
            return if (sequence == 1) yearMonth.atDay(15) else yearMonth.atEndOfMonth()
        }

        @JvmStatic
        fun transportCents(weekBusinessDays: Int, absenceCount: Int, dailyCents: Long): Long {
            if (dailyCents < 0) throw IllegalArgumentException("Transport value cannot be negative.")
            val billableDays = maxOf(0, weekBusinessDays - maxOf(0, absenceCount)).toLong()
            return billableDays * dailyCents
        }
    }
}
