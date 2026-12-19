package br.com.salarycontroller.data

object WorkMode {
    const val MONTHLY = "MONTHLY"
    const val DAILY = "DAILY"

    @JvmStatic
    fun isValid(value: String): Boolean = value == MONTHLY || value == DAILY
}

class SalaryProfile(
    @JvmField val personName: String,
    @JvmField val firstExpectedCents: Long,
    @JvmField val secondExpectedCents: Long,
    @JvmField val transportDailyCents: Long,
    @JvmField val reminderHour: Int,
    @JvmField val reminderMinute: Int,
    @JvmField val calendarDatasetId: String,
    @JvmField val calendarVersion: Int,
    @JvmField val workMode: String = WorkMode.MONTHLY,
    @JvmField val dailyRateCents: Long = 0L,
    @JvmField val id: String = ""
)
