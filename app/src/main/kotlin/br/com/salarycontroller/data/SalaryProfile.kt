package br.com.salarycontroller.data

class SalaryProfile(
    @JvmField val personName: String,
    @JvmField val firstExpectedCents: Long,
    @JvmField val secondExpectedCents: Long,
    @JvmField val transportDailyCents: Long,
    @JvmField val reminderHour: Int,
    @JvmField val reminderMinute: Int,
    @JvmField val calendarDatasetId: String,
    @JvmField val calendarVersion: Int
)
