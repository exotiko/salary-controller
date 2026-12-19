package br.com.salarycontroller.data

class Installment(
    @JvmField val id: String,
    @JvmField val year: Int,
    @JvmField val month: Int,
    @JvmField val sequence: Int,
    @JvmField val nominalDate: String?,
    @JvmField val dueDate: String,
    @JvmField val expectedCents: Long,
    @JvmField val status: String,
    @JvmField val actualCents: Long?,
    @JvmField val receivedDate: String?,
    @JvmField val calendarDatasetId: String,
    @JvmField val calendarVersion: Int,
    @JvmField val transportWeekStart: String?,
    @JvmField val transportWeekBusinessDays: Int,
    @JvmField val transportDailyCents: Long,
    @JvmField val absenceCount: Int,
    @JvmField val employeeId: String = ""
)
