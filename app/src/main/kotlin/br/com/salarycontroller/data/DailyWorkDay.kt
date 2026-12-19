package br.com.salarycontroller.data

class DailyWorkDay(
    @JvmField val id: String,
    @JvmField val workDate: String,
    @JvmField val status: String,
    @JvmField val dailyRateCents: Long,
    @JvmField val transportDailyCents: Long,
    @JvmField val paymentId: String?,
    @JvmField val paymentActualCents: Long?,
    @JvmField val paymentReceivedDate: String?,
    @JvmField val paymentDayCount: Int,
    @JvmField val employeeId: String = ""
) {
    @JvmField val expectedTotalCents: Long = dailyRateCents + transportDailyCents
    val isPaid: Boolean get() = paymentId != null

    companion object {
        const val PLANNED = "PLANNED"
        const val WORKED = "WORKED"
        const val CANCELLED = "CANCELLED"
    }
}

class DailyPayment(
    @JvmField val id: String,
    @JvmField val actualCents: Long,
    @JvmField val receivedDate: String,
    @JvmField val dayIds: List<String>,
    @JvmField val employeeId: String = ""
)
