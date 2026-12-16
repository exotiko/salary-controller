package br.com.salarycontroller.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import br.com.salarycontroller.calendar.InstallmentPlanner
import java.time.LocalDate
import java.util.UUID

class SalaryRepository(context: Context) : AutoCloseable {
    private val helper = SalaryDbHelper(context.applicationContext)

    fun getProfile(): SalaryProfile {
        val db = helper.readableDatabase
        db.rawQuery(
            "SELECT person_name, first_expected_cents, second_expected_cents, transport_daily_cents, " +
                "reminder_hour, reminder_minute, calendar_dataset_id, calendar_version " +
                "FROM salary_profile WHERE id = 1",
            null
        ).use { cursor ->
            if (!cursor.moveToFirst()) throw IllegalStateException("Salary profile row missing")
            return SalaryProfile(
                cursor.getString(0), cursor.getLong(1), cursor.getLong(2),
                cursor.getLong(3), cursor.getInt(4), cursor.getInt(5),
                cursor.getString(6), cursor.getInt(7)
            )
        }
    }

    fun saveProfile(
        personName: String?,
        firstCents: Long,
        secondCents: Long,
        transportDailyCents: Long,
        reminderHour: Int,
        reminderMinute: Int
    ) {
        if (firstCents < 0 || secondCents < 0 || transportDailyCents < 0) {
            throw IllegalArgumentException("Amounts cannot be negative.")
        }
        if (reminderHour < 0 || reminderHour > 23 || reminderMinute < 0 || reminderMinute > 59) {
            throw IllegalArgumentException("Invalid reminder time.")
        }
        val values = ContentValues()
        values.put("person_name", personName?.trim() ?: "")
        values.put("first_expected_cents", firstCents)
        values.put("second_expected_cents", secondCents)
        values.put("transport_daily_cents", transportDailyCents)
        values.put("reminder_hour", reminderHour)
        values.put("reminder_minute", reminderMinute)
        values.put("calendar_dataset_id", "manaus-2027")
        values.put("calendar_version", 1)
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.update("salary_profile", values, "id = 1", null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun syncPlannedInstallments(plans: List<InstallmentPlanner.PlannedInstallment>) {
        syncPlannedInstallments(plans, null)
    }

    fun syncPlannedInstallments(
        plans: List<InstallmentPlanner.PlannedInstallment>,
        onlyUpdateExistingOnOrAfter: LocalDate?
    ) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (plan in plans) {
                var status: String? = null
                db.rawQuery("SELECT status FROM installment WHERE id = ?", arrayOf(plan.id)).use { existing ->
                    if (existing.moveToFirst()) status = existing.getString(0)
                }
                if (onlyUpdateExistingOnOrAfter != null && plan.dueDate.isBefore(onlyUpdateExistingOnOrAfter)) continue
                if ("RECEIVED" == status) continue

                val values = ContentValues()
                values.put("id", plan.id)
                values.put("year", plan.year)
                values.put("month", plan.month)
                values.put("sequence", plan.sequence)
                values.put("nominal_date", plan.nominalDate.toString())
                values.put("due_date", plan.dueDate.toString())
                values.put("expected_cents", plan.expectedCents)
                values.put("status", "UNPAID")
                values.put("calendar_dataset_id", plan.calendarDatasetId)
                values.put("calendar_version", plan.calendarVersion)
                values.put("transport_week_start", plan.transportWeekStart)
                values.put("transport_week_business_days", plan.transportWeekBusinessDays)
                values.put("transport_daily_cents", plan.transportDailyCents)
                values.put("updated_at", LocalDate.now().toString())
                if (status == null) {
                    val row = db.insert("installment", null, values)
                    if (row < 0) throw IllegalStateException("Could not create installment " + plan.id)
                } else {
                    val rows = db.update("installment", values, "id = ?", arrayOf(plan.id))
                    if (rows != 1) throw IllegalStateException("Could not update installment " + plan.id)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listInstallments(): List<Installment> {
        val result = ArrayList<Installment>()
        val db = helper.readableDatabase
        db.rawQuery("SELECT $INSTALLMENT_COLUMNS FROM installment i ORDER BY i.due_date, i.sequence", null).use { c ->
            while (c.moveToNext()) result.add(readInstallment(c))
        }
        return result
    }

    fun getInstallment(id: String): Installment? {
        val db = helper.readableDatabase
        db.rawQuery("SELECT $INSTALLMENT_COLUMNS FROM installment i WHERE i.id = ?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return null
            return readInstallment(c)
        }
    }

    fun listAbsenceDates(installmentId: String): List<String> {
        val result = ArrayList<String>()
        helper.readableDatabase.rawQuery(
            "SELECT absence_date FROM installment_absence WHERE installment_id = ? ORDER BY absence_date",
            arrayOf(installmentId)
        ).use { c ->
            while (c.moveToNext()) result.add(c.getString(0))
        }
        return result
    }

    fun addAbsence(installmentId: String, absenceDate: String) {
        val installment = requireEditableInstallment(installmentId)
        requireDateInPaymentWeek(installment, absenceDate)
        val values = ContentValues()
        values.put("installment_id", installmentId)
        values.put("absence_date", absenceDate)
        helper.writableDatabase.insertOrThrow("installment_absence", null, values)
    }

    fun removeAbsence(installmentId: String, absenceDate: String) {
        val installment = requireEditableInstallment(installmentId)
        requireDateInPaymentWeek(installment, absenceDate)
        helper.writableDatabase.delete(
            "installment_absence",
            "installment_id = ? AND absence_date = ?",
            arrayOf(installmentId, absenceDate)
        )
    }

    private fun requireEditableInstallment(installmentId: String): Installment {
        val installment = getInstallment(installmentId)
            ?: throw IllegalArgumentException("Installment not found: $installmentId")
        if ("UNPAID" != installment.status) {
            throw IllegalStateException("Absences can only be changed on unpaid installments.")
        }
        return installment
    }

    fun ensurePlannedInstallment(
        id: String,
        year: Int,
        month: Int,
        sequence: Int,
        nominalDate: String,
        dueDate: String,
        expectedCents: Long,
        datasetId: String,
        calendarVersion: Int
    ): Boolean {
        if (expectedCents < 0) throw IllegalArgumentException("Expected amount cannot be negative.")
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            var existingStatus: String? = null
            db.rawQuery("SELECT status FROM installment WHERE id = ?", arrayOf(id)).use { existingCursor ->
                if (existingCursor.moveToFirst()) existingStatus = existingCursor.getString(0)
            }
            val values = ContentValues()
            values.put("id", id)
            values.put("year", year)
            values.put("month", month)
            values.put("sequence", sequence)
            values.put("nominal_date", nominalDate)
            values.put("due_date", dueDate)
            values.put("expected_cents", expectedCents)
            values.put("calendar_dataset_id", datasetId)
            values.put("calendar_version", calendarVersion)
            values.put("updated_at", LocalDate.now().toString())
            if (existingStatus == null) {
                values.put("status", "UNPAID")
                db.insertOrThrow("installment", null, values)
                db.setTransactionSuccessful()
                return true
            }
            if ("RECEIVED" == existingStatus) {
                db.setTransactionSuccessful()
                return false
            }
            values.put("status", "UNPAID")
            db.update("installment", values, "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
            return false
        } finally {
            db.endTransaction()
        }
    }

    fun markReceived(id: String, actualCents: Long, receivedDate: String) {
        if (actualCents < 0) throw IllegalArgumentException("Received amount cannot be negative.")
        val values = ContentValues()
        values.put("status", "RECEIVED")
        values.put("actual_cents", actualCents)
        values.put("received_date", receivedDate)
        values.put("updated_at", LocalDate.now().toString())
        if (helper.writableDatabase.update("installment", values, "id = ?", arrayOf(id)) != 1) {
            throw IllegalArgumentException("Installment not found: $id")
        }
        cancelReminders(id)
    }

    fun markUnpaid(id: String) {
        val values = ContentValues()
        values.put("status", "UNPAID")
        values.putNull("actual_cents")
        values.putNull("received_date")
        values.put("updated_at", LocalDate.now().toString())
        if (helper.writableDatabase.update("installment", values, "id = ?", arrayOf(id)) != 1) {
            throw IllegalArgumentException("Installment not found: $id")
        }
    }

    fun listUnpaidInstallments(): List<Installment> {
        val result = ArrayList<Installment>()
        helper.readableDatabase.rawQuery(
            "SELECT $INSTALLMENT_COLUMNS FROM installment i WHERE i.status = 'UNPAID' " +
                "ORDER BY i.due_date, i.sequence",
            null
        ).use { c ->
            while (c.moveToNext()) result.add(readInstallment(c))
        }
        return result
    }

    fun saveReminder(id: String, installmentId: String, kind: String, triggerAt: String, enabled: Boolean) {
        val values = ContentValues()
        values.put("id", id)
        values.put("installment_id", installmentId)
        values.put("kind", kind)
        values.put("trigger_at", triggerAt)
        values.put("enabled", if (enabled) 1 else 0)
        val db = helper.writableDatabase
        val updated = db.update("reminder", values, "installment_id = ? AND kind = ?", arrayOf(installmentId, kind))
        if (updated == 0) db.insertOrThrow("reminder", null, values)
    }

    fun cancelReminders(installmentId: String) {
        val values = ContentValues()
        values.put("enabled", 0)
        helper.writableDatabase.update("reminder", values, "installment_id = ?", arrayOf(installmentId))
    }

    fun listEnabledReminders(): List<ReminderRecord> {
        val result = ArrayList<ReminderRecord>()
        helper.readableDatabase.rawQuery(
            "SELECT id, installment_id, kind, trigger_at FROM reminder WHERE enabled = 1",
            null
        ).use { c ->
            while (c.moveToNext()) {
                result.add(ReminderRecord(c.getString(0), c.getString(1), c.getString(2), c.getString(3)))
            }
        }
        return result
    }

    fun getReminder(id: String): ReminderRecord? {
        helper.readableDatabase.rawQuery(
            "SELECT id, installment_id, kind, trigger_at FROM reminder WHERE id = ? AND enabled = 1",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ReminderRecord(c.getString(0), c.getString(1), c.getString(2), c.getString(3))
        }
    }

    fun disableReminder(id: String) {
        val values = ContentValues()
        values.put("enabled", 0)
        helper.writableDatabase.update("reminder", values, "id = ?", arrayOf(id))
    }

    fun insertReceipt(
        installmentId: String,
        displayName: String,
        mimeType: String,
        relativePath: String,
        sizeBytes: Long
    ): String {
        val id = UUID.randomUUID().toString()
        val values = ContentValues()
        values.put("id", id)
        values.put("installment_id", installmentId)
        values.put("display_name", displayName)
        values.put("mime_type", mimeType)
        values.put("relative_path", relativePath)
        values.put("size_bytes", sizeBytes)
        helper.writableDatabase.insertOrThrow("receipt", null, values)
        return id
    }

    fun listReceipts(installmentId: String): List<ReceiptRecord> {
        val result = ArrayList<ReceiptRecord>()
        helper.readableDatabase.rawQuery(
            "SELECT id, installment_id, display_name, mime_type, relative_path, size_bytes FROM receipt " +
                "WHERE installment_id = ? ORDER BY created_at",
            arrayOf(installmentId)
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    ReceiptRecord(
                        c.getString(0), c.getString(1), c.getString(2),
                        c.getString(3), c.getString(4), c.getLong(5)
                    )
                )
            }
        }
        return result
    }

    fun getReceipt(id: String): ReceiptRecord? {
        helper.readableDatabase.rawQuery(
            "SELECT id, installment_id, display_name, mime_type, relative_path, size_bytes FROM receipt WHERE id = ?",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ReceiptRecord(
                c.getString(0), c.getString(1), c.getString(2),
                c.getString(3), c.getString(4), c.getLong(5)
            )
        }
    }

    fun deleteReceipt(id: String): ReceiptRecord? {
        val record = getReceipt(id)
        if (record != null) helper.writableDatabase.delete("receipt", "id = ?", arrayOf(id))
        return record
    }

    private fun requireDateInPaymentWeek(installment: Installment, absenceDate: String) {
        if (installment.transportWeekStart == null) {
            throw IllegalStateException("Installment has no transport payment period.")
        }
        val periodStart = InstallmentPlanner.paymentPeriodStart(
            installment.year, installment.month, installment.sequence
        )
        val periodEnd = InstallmentPlanner.paymentPeriodEnd(
            installment.year, installment.month, installment.sequence
        )
        val date = LocalDate.parse(absenceDate)
        if (date.isBefore(periodStart) || date.isAfter(periodEnd)) {
            throw IllegalArgumentException("Absence date is outside the payment period.")
        }
    }

    class ReminderRecord internal constructor(
        @JvmField val id: String,
        @JvmField val installmentId: String,
        @JvmField val kind: String,
        @JvmField val triggerAt: String
    )

    class ReceiptRecord internal constructor(
        @JvmField val id: String,
        @JvmField val installmentId: String,
        @JvmField val displayName: String,
        @JvmField val mimeType: String,
        @JvmField val relativePath: String,
        @JvmField val sizeBytes: Long
    )

    override fun close() {
        helper.close()
    }

    companion object {
        private const val INSTALLMENT_COLUMNS =
            "i.id, i.year, i.month, i.sequence, i.nominal_date, i.due_date, i.expected_cents, i.status, " +
                "i.actual_cents, i.received_date, i.calendar_dataset_id, i.calendar_version, " +
                "i.transport_week_start, i.transport_week_business_days, i.transport_daily_cents, " +
                "(SELECT COUNT(*) FROM installment_absence a WHERE a.installment_id = i.id)"

        private fun readInstallment(c: Cursor): Installment {
            val actual: Long? = if (c.isNull(8)) null else c.getLong(8)
            return Installment(
                c.getString(0), c.getInt(1), c.getInt(2), c.getInt(3),
                c.getString(4), c.getString(5), c.getLong(6), c.getString(7), actual,
                c.getString(9), c.getString(10), c.getInt(11),
                if (c.isNull(12)) null else c.getString(12), c.getInt(13), c.getLong(14), c.getInt(15)
            )
        }
    }
}
