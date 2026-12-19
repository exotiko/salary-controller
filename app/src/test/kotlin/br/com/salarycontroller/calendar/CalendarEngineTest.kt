package br.com.salarycontroller.calendar

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CalendarEngineTest {
    private lateinit var engine: CalendarEngine

    @Before
    fun setUp() {
        val input = javaClass.classLoader.getResourceAsStream("manaus_2027.json")
            ?: throw AssertionError("Calendar fixture missing")
        input.use { stream ->
            val data = stream.readAllBytes()
            engine = CalendarEngine.fromJson(String(data, Charsets.UTF_8))
        }
    }

    @Test
    fun everyListedDateAndEveryWeekendIsNonBusiness() {
        for (date in engine.excludedDates.keys) {
            assertFalse(date.toString(), engine.evaluate(date).isBusinessDay)
        }
        assertFalse(engine.evaluate(LocalDate.of(2027, 2, 6)).isBusinessDay)
        assertFalse(engine.evaluate(LocalDate.of(2027, 2, 7)).isBusinessDay)
        assertTrue(engine.evaluate(LocalDate.of(2027, 2, 11)).isBusinessDay)
    }

    @Test
    fun bothTiradentesDatesAndAshWednesdayAreExcluded() {
        assertFalse(engine.evaluate(LocalDate.of(2027, 4, 21)).isBusinessDay)
        assertFalse(engine.evaluate(LocalDate.of(2027, 4, 23)).isBusinessDay)
        assertFalse(engine.evaluate(LocalDate.of(2027, 2, 10)).isBusinessDay)
    }

    @Test
    fun installmentsAdjustBackOverSelectedCalendarDates() {
        assertEquals(LocalDate.of(2027, 4, 15), engine.dueDate(2027, 4, 1))
        assertEquals(LocalDate.of(2027, 4, 30), engine.dueDate(2027, 4, 2))
        assertEquals(LocalDate.of(2027, 4, 15), engine.nominalDate(2027, 4, 1))
        assertEquals(LocalDate.of(2027, 4, 30), engine.nominalDate(2027, 4, 2))
        assertEquals(LocalDate.of(2027, 3, 15), engine.dueDate(2027, 3, 1))
        assertEquals(LocalDate.of(2027, 3, 30), engine.dueDate(2027, 3, 2))
        assertEquals(LocalDate.of(2027, 5, 14), engine.dueDate(2027, 5, 1))
    }

    @Test
    fun februarySecondInstallmentUsesLastDay() {
        assertEquals(LocalDate.of(2027, 2, 28), engine.nominalDate(2027, 2, 2))
        assertEquals(LocalDate.of(2027, 2, 26), engine.dueDate(2027, 2, 2))
        assertEquals(LocalDate.of(2028, 2, 29), CalendarEngine.nominalInstallmentDate(2028, 2, 2))
        assertEquals(LocalDate.of(2027, 2, 28), CalendarEngine.nominalInstallmentDate(2027, 2, 2))
    }

    @Test
    fun datesOutsideSelectedCalendarNeedAnotherSource() {
        assertTrue(engine.evaluate(LocalDate.of(2028, 1, 3)).businessDay == null)
        assertThrows(CalendarEngine.OutsideCalendarCoverageException::class.java) {
            engine.dueDate(2028, 1, 1)
        }
    }

    @Test
    fun invalidMonthAndInstallmentSequenceAreRejected() {
        assertThrows(java.time.DateTimeException::class.java) { engine.dueDate(2027, 13, 1) }
        assertThrows(IllegalArgumentException::class.java) { engine.dueDate(2027, 1, 3) }
    }

    @Test
    fun initialMonthStaysInsideSelectedCalendarCoverage() {
        assertEquals(YearMonth.of(2027, 1), CalendarEngine.initialCoverageMonth(2026, 12))
        assertEquals(YearMonth.of(2027, 7), CalendarEngine.initialCoverageMonth(2027, 7))
        assertEquals(YearMonth.of(2027, 12), CalendarEngine.initialCoverageMonth(2028, 1))
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.initialCoverageMonth(2027, 13) }
    }

    @Test
    fun calendarMustBeTheSelected2027DatasetAndValid() {
        val wrong = JSONObject("{\"datasetId\":\"other\",\"coverage\":{\"year\":2027,\"start\":\"2027-01-01\",\"end\":\"2027-12-31\"},\"entries\":[]}")
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.fromJson(wrong.toString()) }
    }

    @Test
    fun calendarRejectsEntriesOutsideSelectedYear() {
        val invalid = "{\"datasetId\":\"manaus-2027\",\"coverage\":{\"year\":2027,\"start\":\"2027-01-01\",\"end\":\"2027-12-31\"},\"entries\":[{\"date\":\"2028-01-01\",\"name\":\"bad\",\"businessDayEffect\":\"exclude_if_selected\"}]}"
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.fromJson(invalid) }
    }

    @Test
    fun plannerCreatesTwoStableInstallmentSnapshots() {
        val planner = InstallmentPlanner(engine)
        val plans = planner.planMonth(2027, 4, 125000L, 87500L, 1000L, "emp-1")
        assertEquals(2, plans.size)
        assertEquals("profile-emp-1-2027-04-1", plans[0].id)
        assertEquals(LocalDate.of(2027, 4, 15), plans[0].dueDate)
        assertEquals(125000L, plans[0].expectedCents)
        assertEquals("2027-04-01", plans[0].transportWeekStart)
        assertEquals(11, plans[0].transportWeekBusinessDays)
        assertEquals(1000L, plans[0].transportDailyCents)
        assertEquals("profile-emp-1-2027-04-2", plans[1].id)
        assertEquals(LocalDate.of(2027, 4, 30), plans[1].dueDate)
        assertEquals(87500L, plans[1].expectedCents)
        assertEquals("2027-04-16", plans[1].transportWeekStart)
        assertEquals(9, plans[1].transportWeekBusinessDays)
        assertEquals(1, plans[0].calendarVersion)
        assertEquals("manaus-2027", plans[0].calendarDatasetId)
    }

    @Test
    fun transportCountsHalfMonthPeriods() {
        val planner = InstallmentPlanner(engine)
        val june = planner.planMonth(2027, 6, 1000L, 2000L, 1000L, "emp-1")
        assertEquals(LocalDate.of(2027, 6, 15), june[0].dueDate)
        assertEquals("2027-06-01", june[0].transportWeekStart)
        assertEquals(11, june[0].transportWeekBusinessDays)
        assertEquals(LocalDate.of(2027, 6, 30), june[1].dueDate)
        assertEquals("2027-06-16", june[1].transportWeekStart)
        assertEquals(11, june[1].transportWeekBusinessDays)
    }

    @Test
    fun halfMonthPeriodsAreBoundedAtDayOneFifteenAndMonthEnd() {
        val planner = InstallmentPlanner(engine)
        val january = planner.planMonth(2027, 1, 1000L, 2000L, 1000L, "emp-1")
        assertEquals("2027-01-01", january[0].transportWeekStart)
        assertEquals(10, january[0].transportWeekBusinessDays)
        assertEquals("2027-01-16", january[1].transportWeekStart)
        assertEquals(10, january[1].transportWeekBusinessDays)
        val february = planner.planMonth(2027, 2, 1000L, 2000L, 1000L, "emp-1")
        assertEquals("2027-02-01", february[0].transportWeekStart)
        assertEquals(8, february[0].transportWeekBusinessDays)
        assertEquals("2027-02-16", february[1].transportWeekStart)
        assertEquals(9, february[1].transportWeekBusinessDays)
        assertEquals(LocalDate.of(2027, 2, 28), InstallmentPlanner.paymentPeriodEnd(2027, 2, 2))
    }

    @Test
    fun transportPeriodExcludesListedBusinessDays() {
        val planner = InstallmentPlanner(engine)
        val may = planner.planMonth(2027, 5, 1000L, 2000L, 1000L, "emp-1")
        assertEquals(LocalDate.of(2027, 5, 26), may[1].dueDate)
        assertEquals("2027-05-16", may[1].transportWeekStart)
        assertEquals(9, may[1].transportWeekBusinessDays)
        val october = planner.planMonth(2027, 10, 1000L, 2000L, 1000L, "emp-1")
        assertEquals("2027-10-01", october[0].transportWeekStart)
        assertEquals(9, october[0].transportWeekBusinessDays)
    }

    @Test
    fun decemberSecondHalfEndsAtYearEnd() {
        val planner = InstallmentPlanner(engine)
        val december = planner.planMonth(2027, 12, 1000L, 2000L, 1000L, "emp-1")
        assertEquals(LocalDate.of(2027, 12, 30), december[1].dueDate)
        assertEquals("2027-12-16", december[1].transportWeekStart)
        assertEquals(10, december[1].transportWeekBusinessDays)
    }

    @Test
    fun transportCentsClampAtZeroAndUseDailyValue() {
        assertEquals(5000L, InstallmentPlanner.transportCents(5, 0, 1000L))
        assertEquals(4000L, InstallmentPlanner.transportCents(5, 1, 1000L))
        assertEquals(0L, InstallmentPlanner.transportCents(3, 5, 1000L))
        assertEquals(0L, InstallmentPlanner.transportCents(5, 0, 0L))
        assertThrows(IllegalArgumentException::class.java) { InstallmentPlanner.transportCents(5, 0, -1L) }
    }

    @Test
    fun paymentPeriodBusinessDatesListOnlyEligibleDays() {
        val planner = InstallmentPlanner(engine)
        val days = planner.paymentPeriodBusinessDates(2027, 5, 2)
        assertEquals(
            listOf(
                LocalDate.of(2027, 5, 17), LocalDate.of(2027, 5, 18), LocalDate.of(2027, 5, 19),
                LocalDate.of(2027, 5, 20), LocalDate.of(2027, 5, 21), LocalDate.of(2027, 5, 24),
                LocalDate.of(2027, 5, 25), LocalDate.of(2027, 5, 26), LocalDate.of(2027, 5, 31)
            ),
            days
        )
        assertThrows(CalendarEngine.OutsideCalendarCoverageException::class.java) {
            planner.paymentPeriodBusinessDates(2028, 1, 1)
        }
    }
}
