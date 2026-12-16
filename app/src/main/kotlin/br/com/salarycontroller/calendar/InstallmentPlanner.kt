package br.com.salarycontroller.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale

class InstallmentPlanner(private val calendar: CalendarEngine) {

    fun planMonth(
        year: Int,
        month: Int,
        firstExpectedCents: Long,
        secondExpectedCents: Long,
        transportDailyCents: Long
    ): List<PlannedInstallment> {
        if (firstExpectedCents < 0 || secondExpectedCents < 0 || transportDailyCents < 0) {
            throw IllegalArgumentException("Amounts cannot be negative.")
        }
        val plans = ArrayList<PlannedInstallment>(2)
        addPlan(plans, year, month, 1, firstExpectedCents, transportDailyCents)
        addPlan(plans, year, month, 2, secondExpectedCents, transportDailyCents)
        return plans
    }

    private fun addPlan(
        plans: MutableList<PlannedInstallment>,
        year: Int,
        month: Int,
        sequence: Int,
        expectedCents: Long,
        transportDailyCents: Long
    ) {
        val nominal = calendar.nominalDate(year, month, sequence)
        val due = calendar.dueDate(year, month, sequence)
        val weekStart = paymentWeekStart(due)
        val weekBusinessDays = paymentWeekBusinessDates(weekStart).size
        val id = String.format(Locale.ROOT, "profile-1-%04d-%02d-%d", year, month, sequence)
        plans.add(
            PlannedInstallment(
                id, year, month, sequence, nominal, due, expectedCents,
                CALENDAR_VERSION, "manaus-2027", weekStart, weekBusinessDays, transportDailyCents
            )
        )
    }

    /** Business days of the Monday-through-Sunday week; weekday gaps outside coverage fail. */
    fun paymentWeekBusinessDates(weekStart: LocalDate): List<LocalDate> {
        val dates = ArrayList<LocalDate>(5)
        for (offset in 0 until 7) {
            val day = weekStart.plusDays(offset.toLong())
            val weekday = day.dayOfWeek
            if (weekday == DayOfWeek.SATURDAY || weekday == DayOfWeek.SUNDAY) continue
            val result = calendar.evaluate(day)
            if (result.businessDay == null) {
                throw CalendarEngine.OutsideCalendarCoverageException(day.year)
            }
            if (result.isBusinessDay) dates.add(day)
        }
        return dates
    }

    class PlannedInstallment internal constructor(
        @JvmField val id: String,
        @JvmField val year: Int,
        @JvmField val month: Int,
        @JvmField val sequence: Int,
        @JvmField val nominalDate: LocalDate,
        @JvmField val dueDate: LocalDate,
        @JvmField val expectedCents: Long,
        @JvmField val calendarVersion: Int,
        @JvmField val calendarDatasetId: String,
        weekStartDate: LocalDate,
        @JvmField val transportWeekBusinessDays: Int,
        @JvmField val transportDailyCents: Long
    ) {
        @JvmField val transportWeekStart: String = weekStartDate.toString()
    }

    companion object {
        /** Dataset version of the bundled manaus-2027 calendar (see calendar/manaus-2027.json). */
        const val CALENDAR_VERSION = 1

        @JvmStatic
        fun paymentWeekStart(dueDate: LocalDate): LocalDate =
            dueDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        @JvmStatic
        fun transportCents(weekBusinessDays: Int, absenceCount: Int, dailyCents: Long): Long {
            if (dailyCents < 0) throw IllegalArgumentException("Transport value cannot be negative.")
            val billableDays = maxOf(0, weekBusinessDays - maxOf(0, absenceCount)).toLong()
            return billableDays * dailyCents
        }
    }
}
