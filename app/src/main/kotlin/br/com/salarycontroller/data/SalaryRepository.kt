package br.com.salarycontroller.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.receipts.ReceiptStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

class SalaryRepository(context: Context) : AutoCloseable {
    private val appContext: Context = context.applicationContext
    private val helper = SalaryDbHelper(appContext)
    private val statePreferences =
        appContext.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE)
    private var recordingEnabled = true

    init {
        ensureReceiptHashes()
    }

    private fun <T> inTx(block: (SQLiteDatabase) -> T): T {
        val db = helper.writableDatabase
        val outer = !db.inTransaction()
        if (outer) db.beginTransaction()
        try {
            val result = block(db)
            if (outer) db.setTransactionSuccessful()
            return result
        } finally {
            if (outer) db.endTransaction()
        }
    }

    private fun nowDate(): String = LocalDate.now().toString()

    // ----- Employees -----

    fun listEmployees(): List<SalaryProfile> {
        val result = ArrayList<SalaryProfile>()
        helper.readableDatabase.rawQuery(
            "SELECT $EMPLOYEE_COLUMNS FROM employee ORDER BY rowid", null
        ).use { c ->
            while (c.moveToNext()) result.add(readEmployee(c))
        }
        return result
    }

    fun getEmployee(id: String): SalaryProfile? {
        helper.readableDatabase.rawQuery(
            "SELECT $EMPLOYEE_COLUMNS FROM employee WHERE id = ?", arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return readEmployee(c)
        }
    }

    fun getActiveEmployeeId(): String {
        val stored = statePreferences.getString(SalaryDbHelper.KEY_SELECTED_EMPLOYEE, null)
        if (stored != null && employeeExists(stored)) return stored
        val first = firstEmployeeId() ?: throw IllegalStateException("Nenhum funcionário cadastrado.")
        statePreferences.edit().putString(SalaryDbHelper.KEY_SELECTED_EMPLOYEE, first).apply()
        return first
    }

    fun setActiveEmployee(id: String) {
        if (!employeeExists(id)) throw IllegalArgumentException("Funcionário não encontrado.")
        statePreferences.edit().putString(SalaryDbHelper.KEY_SELECTED_EMPLOYEE, id).apply()
    }

    fun getProfile(): SalaryProfile =
        getEmployee(getActiveEmployeeId()) ?: throw IllegalStateException("Salary profile row missing")

    fun addEmployee(
        personName: String?,
        firstCents: Long,
        secondCents: Long,
        transportDailyCents: Long,
        reminderHour: Int,
        reminderMinute: Int,
        workMode: String = WorkMode.MONTHLY,
        dailyRateCents: Long = 0L
    ): String {
        validateProfileValues(
            firstCents, secondCents, transportDailyCents, reminderHour, reminderMinute,
            workMode, dailyRateCents
        )
        return inTx { db ->
            val id = UUID.randomUUID().toString()
            val values = ContentValues()
            values.put("id", id)
            values.put("person_name", personName?.trim() ?: "")
            values.put("first_expected_cents", firstCents)
            values.put("second_expected_cents", secondCents)
            values.put("transport_daily_cents", transportDailyCents)
            values.put("reminder_hour", reminderHour)
            values.put("reminder_minute", reminderMinute)
            values.put("calendar_dataset_id", "manaus-2027")
            values.put("calendar_version", 1)
            values.put("work_mode", workMode)
            values.put("daily_rate_cents", dailyRateCents)
            db.insertOrThrow("employee", null, values)
            val row = rowJson(db, "employee", "id = ?", arrayOf(id)) ?: error("Employee insert failed")
            val payload = copyWithout(row, setOf("revision"))
            enqueueUpsert(db, "employee", id, payload, fieldKeysOf(payload), 0)
            id
        }
    }

    fun saveProfile(
        personName: String?,
        firstCents: Long,
        secondCents: Long,
        transportDailyCents: Long,
        reminderHour: Int,
        reminderMinute: Int,
        workMode: String = WorkMode.MONTHLY,
        dailyRateCents: Long = 0L
    ) {
        saveEmployeeProfile(
            getActiveEmployeeId(), personName, firstCents, secondCents, transportDailyCents,
            reminderHour, reminderMinute, workMode, dailyRateCents
        )
    }

    fun saveEmployeeProfile(
        employeeId: String,
        personName: String?,
        firstCents: Long,
        secondCents: Long,
        transportDailyCents: Long,
        reminderHour: Int,
        reminderMinute: Int,
        workMode: String = WorkMode.MONTHLY,
        dailyRateCents: Long = 0L
    ) {
        validateProfileValues(
            firstCents, secondCents, transportDailyCents, reminderHour, reminderMinute,
            workMode, dailyRateCents
        )
        if (!employeeExists(employeeId)) throw IllegalArgumentException("Funcionário não encontrado.")
        inTx { db ->
            val old = rowJson(db, "employee", "id = ?", arrayOf(employeeId))
                ?: throw IllegalArgumentException("Funcionário não encontrado.")
            val changed = ContentValues()
            val values = ContentValues()
            values.put("person_name", personName?.trim() ?: "")
            values.put("first_expected_cents", firstCents)
            values.put("second_expected_cents", secondCents)
            values.put("transport_daily_cents", transportDailyCents)
            values.put("reminder_hour", reminderHour)
            values.put("reminder_minute", reminderMinute)
            values.put("calendar_dataset_id", "manaus-2027")
            values.put("calendar_version", 1)
            values.put("work_mode", workMode)
            values.put("daily_rate_cents", dailyRateCents)
            val (payload, keys) = partialPayload(old, values)
            if (keys.isNotEmpty()) {
                changed.putAll(values)
                changed.put("updated_at", nowDate())
                val updateValues = ContentValues()
                updateValues.putAll(changed)
                val rows = db.update("employee", updateValues, "id = ?", arrayOf(employeeId))
                if (rows != 1) throw IllegalStateException("Could not update employee $employeeId")
                val opPayload = JSONObject(payload.toString())
                opPayload.put("updated_at", nowDate())
                enqueueUpsert(db, "employee", employeeId, opPayload, keys, old.optLong("revision", 0))
            } else {
                db.update("employee", ContentValues().apply { put("updated_at", nowDate()) }, "id = ?", arrayOf(employeeId))
            }
        }
    }

    fun deleteEmployee(id: String) {
        if (!employeeExists(id)) throw IllegalArgumentException("Funcionário não encontrado.")
        inTx { db ->
            if (employeeCount(db) <= 1) {
                throw IllegalArgumentException("Mantenha ao menos um funcionário cadastrado.")
            }
            if (employeeHasHistory(db, id)) {
                throw IllegalArgumentException("Funcionário possui histórico de pagamentos e não pode ser removido.")
            }
            val old = rowJson(db, "employee", "id = ?", arrayOf(id))
            db.delete("employee", "id = ?", arrayOf(id))
            insertTombstone(db, "employee", id)
            enqueueDelete(db, "employee", id, old?.optLong("revision", 0) ?: 0)
            if (getActiveEmployeeId() == id) {
                val first = firstEmployeeId() ?: throw IllegalStateException("Nenhum funcionário cadastrado.")
                statePreferences.edit().putString(SalaryDbHelper.KEY_SELECTED_EMPLOYEE, first).apply()
            }
        }
    }

    private fun validateProfileValues(
        firstCents: Long,
        secondCents: Long,
        transportDailyCents: Long,
        reminderHour: Int,
        reminderMinute: Int,
        workMode: String,
        dailyRateCents: Long
    ) {
        if (firstCents < 0 || secondCents < 0 || transportDailyCents < 0 || dailyRateCents < 0) {
            throw IllegalArgumentException("Amounts cannot be negative.")
        }
        if (reminderHour < 0 || reminderHour > 23 || reminderMinute < 0 || reminderMinute > 59) {
            throw IllegalArgumentException("Invalid reminder time.")
        }
        if (!WorkMode.isValid(workMode)) {
            throw IllegalArgumentException("Invalid work mode.")
        }
    }

    private fun readEmployee(c: Cursor): SalaryProfile = SalaryProfile(
        c.getString(1), c.getLong(2), c.getLong(3), c.getLong(4), c.getInt(5), c.getInt(6),
        c.getString(7), c.getInt(8), c.getString(9), c.getLong(10), c.getString(0)
    )

    private fun employeeExists(id: String): Boolean {
        helper.readableDatabase.rawQuery(
            "SELECT 1 FROM employee WHERE id = ?", arrayOf(id)
        ).use { c ->
            return c.moveToFirst()
        }
    }

    private fun firstEmployeeId(): String? {
        helper.readableDatabase.rawQuery("SELECT id FROM employee ORDER BY rowid LIMIT 1", null).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    private fun employeeCount(db: SQLiteDatabase): Int {
        db.rawQuery("SELECT COUNT(*) FROM employee", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun employeeHasHistory(db: SQLiteDatabase, id: String): Boolean {
        val args = arrayOf(id, id)
        db.rawQuery(
            "SELECT 1 FROM installment WHERE employee_id = ? " +
                "UNION ALL SELECT 1 FROM daily_work_day WHERE employee_id = ? LIMIT 1",
            args
        ).use { c ->
            return c.moveToFirst()
        }
    }

    // ----- Installments and absences -----

    fun syncPlannedInstallments(plans: List<InstallmentPlanner.PlannedInstallment>) {
        syncPlannedInstallments(plans, null)
    }

    fun syncPlannedInstallments(
        plans: List<InstallmentPlanner.PlannedInstallment>,
        onlyUpdateExistingOnOrAfter: LocalDate?
    ) {
        inTx { db ->
            for (plan in plans) {
                if (onlyUpdateExistingOnOrAfter != null && plan.dueDate.isBefore(onlyUpdateExistingOnOrAfter)) continue
                val old = rowJson(db, "installment", "id = ?", arrayOf(plan.id))
                val status = old?.optString("status")
                if ("RECEIVED" == status) continue
                val values = ContentValues()
                values.put("employee_id", plan.employeeId)
                values.put("year", plan.year)
                values.put("month", plan.month)
                values.put("sequence", plan.sequence)
                values.put("nominal_date", plan.nominalDate.toString())
                values.put("due_date", plan.dueDate.toString())
                values.put("expected_cents", plan.expectedCents)
                values.put("calendar_dataset_id", plan.calendarDatasetId)
                values.put("calendar_version", plan.calendarVersion)
                values.put("transport_week_start", plan.transportWeekStart)
                values.put("transport_week_business_days", plan.transportWeekBusinessDays)
                values.put("transport_daily_cents", plan.transportDailyCents)
                if (old == null) {
                    values.put("id", plan.id)
                    values.put("status", "UNPAID")
                    db.insertOrThrow("installment", null, values)
                    val row = rowJson(db, "installment", "id = ?", arrayOf(plan.id))!!
                    val payload = copyWithout(row, setOf("revision"))
                    enqueueUpsert(db, "installment", plan.id, payload, fieldKeysOf(payload), 0)
                } else {
                    val (payload, keys) = partialPayload(old, values)
                    if (keys.isNotEmpty()) {
                        values.put("updated_at", nowDate())
                        db.update("installment", values, "id = ?", arrayOf(plan.id))
                        payload.put("updated_at", nowDate())
                        enqueueUpsert(db, "installment", plan.id, payload, keys, old.optLong("revision", 0))
                    }
                }
            }
        }
    }

    fun listInstallments(): List<Installment> = listInstallments(getActiveEmployeeId())

    fun listInstallments(employeeId: String): List<Installment> {
        val result = ArrayList<Installment>()
        helper.readableDatabase.rawQuery(
            "SELECT $INSTALLMENT_COLUMNS FROM installment i WHERE i.employee_id = ? " +
                "ORDER BY i.due_date, i.sequence",
            arrayOf(employeeId)
        ).use { c ->
            while (c.moveToNext()) result.add(readInstallment(c))
        }
        return result
    }

    fun getInstallment(id: String): Installment? {
        helper.readableDatabase.rawQuery(
            "SELECT $INSTALLMENT_COLUMNS FROM installment i WHERE i.id = ?", arrayOf(id)
        ).use { c ->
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
        inTx { db ->
            val values = ContentValues()
            values.put("installment_id", installmentId)
            values.put("absence_date", absenceDate)
            db.insertOrThrow("installment_absence", null, values)
            val row = rowJson(
                db, "installment_absence", "installment_id = ? AND absence_date = ?",
                arrayOf(installmentId, absenceDate)
            )!!
            val payload = copyWithout(row, setOf("revision"))
            val entityId = absenceEntityId(installmentId, absenceDate)
            enqueueUpsert(db, "absence", entityId, payload, listOf("absence_date"), 0)
        }
    }

    fun removeAbsence(installmentId: String, absenceDate: String) {
        val installment = requireEditableInstallment(installmentId)
        requireDateInPaymentWeek(installment, absenceDate)
        inTx { db ->
            val old = rowJson(
                db, "installment_absence", "installment_id = ? AND absence_date = ?",
                arrayOf(installmentId, absenceDate)
            )
            val deleted = db.delete(
                "installment_absence",
                "installment_id = ? AND absence_date = ?",
                arrayOf(installmentId, absenceDate)
            )
            if (deleted > 0) {
                val entityId = absenceEntityId(installmentId, absenceDate)
                insertTombstone(db, "absence", entityId)
                enqueueDelete(db, "absence", entityId, old?.optLong("revision", 0) ?: 0)
            }
        }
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
        return inTx { db ->
            val old = rowJson(db, "installment", "id = ?", arrayOf(id))
            if (old != null && "RECEIVED" == old.optString("status")) return@inTx false
            val values = ContentValues()
            values.put("employee_id", getActiveEmployeeId())
            values.put("year", year)
            values.put("month", month)
            values.put("sequence", sequence)
            values.put("nominal_date", nominalDate)
            values.put("due_date", dueDate)
            values.put("expected_cents", expectedCents)
            values.put("calendar_dataset_id", datasetId)
            values.put("calendar_version", calendarVersion)
            if (old == null) {
                values.put("id", id)
                values.put("status", "UNPAID")
                db.insertOrThrow("installment", null, values)
                val row = rowJson(db, "installment", "id = ?", arrayOf(id))!!
                val payload = copyWithout(row, setOf("revision"))
                enqueueUpsert(db, "installment", id, payload, fieldKeysOf(payload), 0)
                true
            } else {
                val (payload, keys) = partialPayload(old, values)
                if (keys.isNotEmpty()) {
                    values.put("updated_at", nowDate())
                    db.update("installment", values, "id = ?", arrayOf(id))
                    payload.put("updated_at", nowDate())
                    enqueueUpsert(db, "installment", id, payload, keys, old.optLong("revision", 0))
                }
                false
            }
        }
    }

    fun markReceived(id: String, actualCents: Long, receivedDate: String) {
        if (actualCents < 0) throw IllegalArgumentException("Received amount cannot be negative.")
        inTx { db ->
            val old = rowJson(db, "installment", "id = ?", arrayOf(id))
                ?: throw IllegalArgumentException("Installment not found: $id")
            val values = ContentValues()
            values.put("status", "RECEIVED")
            values.put("actual_cents", actualCents)
            values.put("received_date", receivedDate)
            val (payload, keys) = partialPayload(old, values)
            values.put("updated_at", nowDate())
            payload.put("updated_at", nowDate())
            if (db.update("installment", values, "id = ?", arrayOf(id)) != 1) {
                throw IllegalArgumentException("Installment not found: $id")
            }
            if (keys.isNotEmpty()) {
                enqueueUpsert(db, "installment", id, payload, keys, old.optLong("revision", 0))
            }
            cancelReminders(id)
        }
    }

    fun markUnpaid(id: String) {
        inTx { db ->
            val old = rowJson(db, "installment", "id = ?", arrayOf(id))
                ?: throw IllegalArgumentException("Installment not found: $id")
            val values = ContentValues()
            values.put("status", "UNPAID")
            values.putNull("actual_cents")
            values.putNull("received_date")
            val (payload, keys) = partialPayload(old, values)
            values.put("updated_at", nowDate())
            payload.put("updated_at", nowDate())
            if (db.update("installment", values, "id = ?", arrayOf(id)) != 1) {
                throw IllegalArgumentException("Installment not found: $id")
            }
            if (keys.isNotEmpty()) {
                enqueueUpsert(db, "installment", id, payload, keys, old.optLong("revision", 0))
            }
        }
    }

    fun listUnpaidInstallments(): List<Installment> = listUnpaidInstallments(getActiveEmployeeId())

    fun listUnpaidInstallments(employeeId: String): List<Installment> {
        val result = ArrayList<Installment>()
        helper.readableDatabase.rawQuery(
            "SELECT $INSTALLMENT_COLUMNS FROM installment i WHERE i.status = 'UNPAID' AND i.employee_id = ? " +
                "ORDER BY i.due_date, i.sequence",
            arrayOf(employeeId)
        ).use { c ->
            while (c.moveToNext()) result.add(readInstallment(c))
        }
        return result
    }

    // ----- Reminders (logical shared state) -----

    fun saveReminder(id: String, installmentId: String, kind: String, triggerAt: String, enabled: Boolean) {
        inTx { db ->
            val existing = rowJson(db, "reminder", "installment_id = ? AND kind = ?", arrayOf(installmentId, kind))
                ?: rowJson(db, "reminder", "id = ?", arrayOf(id))
            val targetId = existing?.optString("id") ?: id
            val values = ContentValues()
            values.put("id", targetId)
            values.put("installment_id", installmentId)
            values.put("kind", kind)
            values.put("trigger_at", triggerAt)
            values.put("enabled", if (enabled) 1 else 0)
            if (existing == null) {
                db.insertOrThrow("reminder", null, values)
                val row = rowJson(db, "reminder", "id = ?", arrayOf(targetId))!!
                val payload = copyWithout(row, setOf("revision"))
                enqueueUpsert(db, "reminder", targetId, payload, fieldKeysOf(payload), 0)
            } else {
                val (payload, keys) = partialPayload(existing, values)
                if (keys.isNotEmpty()) {
                    db.update("reminder", values, "id = ?", arrayOf(targetId))
                    enqueueUpsert(db, "reminder", targetId, payload, keys, existing.optLong("revision", 0))
                }
            }
        }
    }

    fun cancelReminders(installmentId: String) {
        inTx { db ->
            val rows = ArrayList<JSONObject>()
            db.rawQuery(
                "SELECT * FROM reminder WHERE installment_id = ? AND enabled = 1",
                arrayOf(installmentId)
            ).use { c ->
                while (c.moveToNext()) rows.add(cursorRow(c))
            }
            for (row in rows) {
                val id = row.getString("id")
                val values = ContentValues().apply { put("enabled", 0) }
                db.update("reminder", values, "id = ?", arrayOf(id))
                val payload = JSONObject().put("enabled", 0)
                enqueueUpsert(db, "reminder", id, payload, listOf("enabled"), row.optLong("revision", 0))
            }
        }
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

    fun listAllReminderRecords(): List<ReminderRecord> {
        val result = ArrayList<ReminderRecord>()
        helper.readableDatabase.rawQuery(
            "SELECT id, installment_id, kind, trigger_at FROM reminder ORDER BY id",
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
        inTx { db ->
            val old = rowJson(db, "reminder", "id = ?", arrayOf(id)) ?: return@inTx
            if (old.optInt("enabled", 0) == 0) return@inTx
            db.update("reminder", ContentValues().apply { put("enabled", 0) }, "id = ?", arrayOf(id))
            val payload = JSONObject().put("enabled", 0)
            enqueueUpsert(db, "reminder", id, payload, listOf("enabled"), old.optLong("revision", 0))
        }
    }

    // ----- Receipts -----

    fun insertReceipt(
        installmentId: String,
        displayName: String,
        mimeType: String,
        relativePath: String,
        sizeBytes: Long,
        contentSha256: String = ""
    ): String = insertReceiptRow(installmentId, null, displayName, mimeType, relativePath, sizeBytes, contentSha256)

    fun insertDailyPaymentReceipt(
        paymentId: String,
        displayName: String,
        mimeType: String,
        relativePath: String,
        sizeBytes: Long,
        contentSha256: String = ""
    ): String = insertReceiptRow(null, paymentId, displayName, mimeType, relativePath, sizeBytes, contentSha256)

    private fun insertReceiptRow(
        installmentId: String?,
        dailyPaymentId: String?,
        displayName: String,
        mimeType: String,
        relativePath: String,
        sizeBytes: Long,
        contentSha256: String
    ): String = inTx { db ->
        val id = UUID.randomUUID().toString()
        val values = ContentValues()
        values.put("id", id)
        if (installmentId != null) values.put("installment_id", installmentId) else values.putNull("installment_id")
        if (dailyPaymentId != null) values.put("daily_payment_id", dailyPaymentId) else values.putNull("daily_payment_id")
        values.put("display_name", displayName)
        values.put("mime_type", mimeType)
        values.put("relative_path", relativePath)
        values.put("size_bytes", sizeBytes)
        values.put("content_sha256", contentSha256)
        values.put("blob_state", "LOCAL")
        db.insertOrThrow("receipt", null, values)
        val row = rowJson(db, "receipt", "id = ?", arrayOf(id))!!
        val payload = copyWithout(row, setOf("revision", "blob_state"))
        enqueueUpsert(db, "receipt", id, payload, fieldKeysOf(payload), 0)
        id
    }

    fun listReceipts(installmentId: String): List<ReceiptRecord> =
        queryReceipts("installment_id = ?", arrayOf(installmentId))

    fun listDailyPaymentReceipts(paymentId: String): List<ReceiptRecord> =
        queryReceipts("daily_payment_id = ?", arrayOf(paymentId))

    fun listAllReceiptRecords(): List<ReceiptRecord> =
        queryReceipts("1 = 1", emptyArray())

    private fun queryReceipts(selection: String, args: Array<String>): List<ReceiptRecord> {
        val result = ArrayList<ReceiptRecord>()
        helper.readableDatabase.rawQuery(
            "SELECT id, installment_id, daily_payment_id, display_name, mime_type, relative_path, size_bytes, " +
                "content_sha256, blob_state FROM receipt WHERE $selection ORDER BY created_at, rowid",
            args
        ).use { c ->
            while (c.moveToNext()) result.add(readReceiptRecord(c))
        }
        return result
    }

    fun getReceipt(id: String): ReceiptRecord? {
        helper.readableDatabase.rawQuery(
            "SELECT id, installment_id, daily_payment_id, display_name, mime_type, relative_path, size_bytes, " +
                "content_sha256, blob_state FROM receipt WHERE id = ?",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return readReceiptRecord(c)
        }
    }

    private fun readReceiptRecord(c: Cursor): ReceiptRecord = ReceiptRecord(
        c.getString(0),
        if (c.isNull(1)) null else c.getString(1),
        if (c.isNull(2)) null else c.getString(2),
        c.getString(3), c.getString(4), c.getString(5), c.getLong(6),
        c.getString(7) ?: "", c.getString(8) ?: "LOCAL"
    )

    fun deleteReceipt(id: String): ReceiptRecord? = inTx { db ->
        val record = getReceipt(id)
        if (record == null) return@inTx null
        val old = rowJson(db, "receipt", "id = ?", arrayOf(id))
        db.delete("receipt", "id = ?", arrayOf(id))
        insertTombstone(db, "receipt", id)
        enqueueDelete(db, "receipt", id, old?.optLong("revision", 0) ?: 0)
        record
    }

    fun updateReceiptBlobState(id: String, state: String) {
        inTx { db ->
            db.update("receipt", ContentValues().apply { put("blob_state", state) }, "id = ?", arrayOf(id))
        }
    }

    fun updateReceiptHash(id: String, sha256: String) {
        inTx { db ->
            db.update("receipt", ContentValues().apply { put("content_sha256", sha256) }, "id = ?", arrayOf(id))
        }
    }

    fun <T> withoutChangeCapture(block: () -> T): T {
        val previous = recordingEnabled
        recordingEnabled = false
        try {
            return block()
        } finally {
            recordingEnabled = previous
        }
    }

    fun resetSyncQueueAfterBootstrap() {
        inTx { db ->
            db.execSQL("DELETE FROM pending_op")
            db.execSQL("DELETE FROM sync_tombstone")
        }
    }

    private fun ensureReceiptHashes() {
        val receipts = listAllReceiptRecords().filter { it.contentSha256.isBlank() }
        if (receipts.isEmpty()) return
        val dir = File(appContext.filesDir, "receipts")
        inTx { db ->
            for (record in receipts) {
                val file = File(dir, record.relativePath)
                if (file.parentFile == dir && file.isFile) {
                    val hash = ReceiptStore.sha256Hex(file)
                    db.update(
                        "receipt",
                        ContentValues().apply { put("content_sha256", hash) },
                        "id = ?",
                        arrayOf(record.id)
                    )
                }
            }
        }
    }

    // ----- Daily work -----

    fun listDailyWorkDays(): List<DailyWorkDay> = listDailyWorkDays(getActiveEmployeeId())

    fun listDailyWorkDays(employeeId: String): List<DailyWorkDay> =
        queryDailyWorkDays(
            "$DAILY_DAY_SELECT WHERE d.employee_id = ? ORDER BY d.work_date",
            arrayOf(employeeId)
        )

    fun getDailyWorkDay(id: String): DailyWorkDay? =
        queryDailyWorkDays("$DAILY_DAY_SELECT WHERE d.id = ?", arrayOf(id)).firstOrNull()

    private fun queryDailyWorkDays(sql: String, args: Array<String>?): List<DailyWorkDay> {
        val result = ArrayList<DailyWorkDay>()
        helper.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) result.add(readDailyWorkDay(c))
        }
        return result
    }

    private fun readDailyWorkDay(c: Cursor): DailyWorkDay = DailyWorkDay(
        c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4),
        if (c.isNull(5)) null else c.getString(5),
        if (c.isNull(6)) null else c.getLong(6),
        if (c.isNull(7)) null else c.getString(7),
        c.getInt(8), c.getString(9)
    )

    fun addDailyWorkDay(
        workDate: String,
        status: String,
        dailyRateCents: Long,
        transportDailyCents: Long
    ): String = addDailyWorkDay(getActiveEmployeeId(), workDate, status, dailyRateCents, transportDailyCents)

    fun addDailyWorkDay(
        employeeId: String,
        workDate: String,
        status: String,
        dailyRateCents: Long,
        transportDailyCents: Long
    ): String {
        if (status != DailyWorkDay.PLANNED && status != DailyWorkDay.WORKED) {
            throw IllegalArgumentException("Invalid daily work status.")
        }
        if (dailyRateCents < 0 || transportDailyCents < 0) {
            throw IllegalArgumentException("Amounts cannot be negative.")
        }
        if (!employeeExists(employeeId)) throw IllegalArgumentException("Funcionário não encontrado.")
        val date = parseIsoDate(workDate)
        return inTx { db ->
            if (dailyDateExists(db, employeeId, date, null)) {
                throw IllegalArgumentException("Já existe um dia cadastrado nesta data.")
            }
            val id = UUID.randomUUID().toString()
            val values = ContentValues()
            values.put("id", id)
            values.put("employee_id", employeeId)
            values.put("work_date", date)
            values.put("status", status)
            values.put("daily_rate_cents", dailyRateCents)
            values.put("transport_daily_cents", transportDailyCents)
            db.insertOrThrow("daily_work_day", null, values)
            val row = rowJson(db, "daily_work_day", "id = ?", arrayOf(id))!!
            val payload = copyWithout(row, setOf("revision"))
            enqueueUpsert(db, "daily_work_day", id, payload, fieldKeysOf(payload), 0)
            id
        }
    }

    fun rescheduleDailyWorkDay(id: String, newDate: String) {
        val existing = requireDailyWorkDay(id)
        if (DailyWorkDay.WORKED == existing.status) {
            throw IllegalStateException("Dias trabalhados não podem ser reagendados.")
        }
        val date = parseIsoDate(newDate)
        inTx { db ->
            if (dailyDateExists(db, existing.employeeId, date, id)) {
                throw IllegalArgumentException("Já existe um dia cadastrado nesta data.")
            }
            val old = rowJson(db, "daily_work_day", "id = ?", arrayOf(id))!!
            val values = ContentValues()
            values.put("work_date", date)
            values.put("status", DailyWorkDay.PLANNED)
            val (payload, keys) = partialPayload(old, values)
            values.put("updated_at", nowDate())
            payload.put("updated_at", nowDate())
            db.update("daily_work_day", values, "id = ?", arrayOf(id))
            if (keys.isNotEmpty()) {
                enqueueUpsert(db, "daily_work_day", id, payload, keys, old.optLong("revision", 0))
            }
        }
    }

    fun cancelDailyWorkDay(id: String) {
        val existing = requireDailyWorkDay(id)
        if (DailyWorkDay.WORKED == existing.status) {
            throw IllegalStateException("Dias trabalhados não podem ser cancelados.")
        }
        if (DailyWorkDay.CANCELLED == existing.status) return
        updateDailyStatus(id, DailyWorkDay.CANCELLED)
    }

    fun markDailyWorkDayWorked(id: String) {
        val existing = requireDailyWorkDay(id)
        if (DailyWorkDay.PLANNED != existing.status) {
            throw IllegalStateException("Apenas dias agendados podem ser marcados como trabalhados.")
        }
        updateDailyStatus(id, DailyWorkDay.WORKED)
    }

    private fun updateDailyStatus(id: String, status: String) {
        inTx { db ->
            val old = rowJson(db, "daily_work_day", "id = ?", arrayOf(id))!!
            val values = ContentValues().apply { put("status", status) }
            val (payload, keys) = partialPayload(old, values)
            values.put("updated_at", nowDate())
            payload.put("updated_at", nowDate())
            db.update("daily_work_day", values, "id = ?", arrayOf(id))
            if (keys.isNotEmpty()) {
                enqueueUpsert(db, "daily_work_day", id, payload, keys, old.optLong("revision", 0))
            }
        }
    }

    fun updateOpenDailyWorkSnapshots(dailyRateCents: Long, transportDailyCents: Long) {
        updateOpenDailyWorkSnapshots(getActiveEmployeeId(), dailyRateCents, transportDailyCents)
    }

    fun updateOpenDailyWorkSnapshots(
        employeeId: String,
        dailyRateCents: Long,
        transportDailyCents: Long
    ) {
        if (dailyRateCents < 0 || transportDailyCents < 0) {
            throw IllegalArgumentException("Amounts cannot be negative.")
        }
        inTx { db ->
            val rows = ArrayList<JSONObject>()
            db.rawQuery(
                "SELECT * FROM daily_work_day WHERE employee_id = ? AND (status = ? OR " +
                    "(status = ? AND id NOT IN (SELECT work_day_id FROM daily_payment_day)))",
                arrayOf(employeeId, DailyWorkDay.PLANNED, DailyWorkDay.WORKED)
            ).use { c ->
                while (c.moveToNext()) rows.add(cursorRow(c))
            }
            for (old in rows) {
                val values = ContentValues()
                values.put("daily_rate_cents", dailyRateCents)
                values.put("transport_daily_cents", transportDailyCents)
                val (payload, keys) = partialPayload(old, values)
                if (keys.isEmpty()) continue
                values.put("updated_at", nowDate())
                payload.put("updated_at", nowDate())
                val id = old.getString("id")
                db.update("daily_work_day", values, "id = ?", arrayOf(id))
                enqueueUpsert(db, "daily_work_day", id, payload, keys, old.optLong("revision", 0))
            }
        }
    }

    fun recordDailyPayment(dayIds: List<String>, actualCents: Long, receivedDate: String): DailyPayment =
        recordDailyPayment(getActiveEmployeeId(), dayIds, actualCents, receivedDate)

    fun recordDailyPayment(
        employeeId: String,
        dayIds: List<String>,
        actualCents: Long,
        receivedDate: String
    ): DailyPayment {
        if (actualCents < 0) throw IllegalArgumentException("Received amount cannot be negative.")
        if (dayIds.isEmpty()) throw IllegalArgumentException("Selecione ao menos um dia trabalhado.")
        if (dayIds.distinct().size != dayIds.size) throw IllegalArgumentException("Dias duplicados no pagamento.")
        if (!employeeExists(employeeId)) throw IllegalArgumentException("Funcionário não encontrado.")
        val date = parseIsoDate(receivedDate)
        return inTx { db ->
            for (dayId in dayIds) {
                db.rawQuery(
                    "SELECT d.status, l.payment_id, d.employee_id FROM daily_work_day d " +
                        "LEFT JOIN daily_payment_day l ON l.work_day_id = d.id WHERE d.id = ?",
                    arrayOf(dayId)
                ).use { c ->
                    if (!c.moveToFirst()) throw IllegalArgumentException("Dia não encontrado: $dayId")
                    if (c.getString(2) != employeeId) throw IllegalArgumentException("Dia pertence a outro funcionário.")
                    if (DailyWorkDay.WORKED != c.getString(0)) {
                        throw IllegalStateException("Apenas dias trabalhados podem ser pagos.")
                    }
                    if (!c.isNull(1)) throw IllegalStateException("Um dos dias selecionados já foi pago.")
                }
            }
            val paymentId = UUID.randomUUID().toString()
            val paymentValues = ContentValues()
            paymentValues.put("id", paymentId)
            paymentValues.put("employee_id", employeeId)
            paymentValues.put("actual_cents", actualCents)
            paymentValues.put("received_date", date)
            db.insertOrThrow("daily_payment", null, paymentValues)
            for (dayId in dayIds) {
                val link = ContentValues()
                link.put("payment_id", paymentId)
                link.put("work_day_id", dayId)
                db.insertOrThrow("daily_payment_day", null, link)
            }
            val row = rowJson(db, "daily_payment", "id = ?", arrayOf(paymentId))!!
            val payload = copyWithout(row, setOf("revision"))
            payload.put("day_ids", JSONArray(dayIds))
            val keys = fieldKeysOf(payload)
            enqueueUpsert(db, "daily_payment", paymentId, payload, keys, 0)
            DailyPayment(paymentId, actualCents, date, dayIds, employeeId)
        }
    }

    fun getDailyPayment(id: String): DailyPayment? {
        val db = helper.readableDatabase
        var payment: DailyPayment? = null
        db.rawQuery(
            "SELECT id, actual_cents, received_date, employee_id FROM daily_payment WHERE id = ?",
            arrayOf(id)
        ).use { c ->
            if (c.moveToFirst()) {
                val dayIds = ArrayList<String>()
                db.rawQuery(
                    "SELECT work_day_id FROM daily_payment_day WHERE payment_id = ? ORDER BY work_day_id",
                    arrayOf(id)
                ).use { links ->
                    while (links.moveToNext()) dayIds.add(links.getString(0))
                }
                payment = DailyPayment(c.getString(0), c.getLong(1), c.getString(2), dayIds, c.getString(3))
            }
        }
        return payment
    }

    fun deleteDailyPayment(id: String): Boolean = inTx { db ->
        val old = rowJson(db, "daily_payment", "id = ?", arrayOf(id)) ?: return@inTx false
        val linkedReceipts = ArrayList<JSONObject>()
        db.rawQuery("SELECT * FROM receipt WHERE daily_payment_id = ?", arrayOf(id)).use { c ->
            while (c.moveToNext()) linkedReceipts.add(cursorRow(c))
        }
        for (receipt in linkedReceipts) {
            val receiptId = receipt.getString("id")
            db.delete("receipt", "id = ?", arrayOf(receiptId))
            insertTombstone(db, "receipt", receiptId)
            enqueueDelete(db, "receipt", receiptId, receipt.optLong("revision", 0))
            val relative = receipt.optString("relative_path", "")
            if (relative.isNotEmpty()) {
                val dir = File(appContext.filesDir, "receipts")
                val file = File(dir, relative)
                if (file.parentFile == dir && file.isFile) file.delete()
            }
        }
        db.delete("daily_payment", "id = ?", arrayOf(id))
        insertTombstone(db, "daily_payment", id)
        enqueueDelete(db, "daily_payment", id, old.optLong("revision", 0))
        true
    }

    private fun requireDailyWorkDay(id: String): DailyWorkDay =
        getDailyWorkDay(id) ?: throw IllegalArgumentException("Dia não encontrado: $id")

    private fun dailyDateExists(
        db: SQLiteDatabase,
        employeeId: String,
        workDate: String,
        excludingId: String?
    ): Boolean {
        val sql = if (excludingId == null) {
            "SELECT 1 FROM daily_work_day WHERE employee_id = ? AND work_date = ?"
        } else {
            "SELECT 1 FROM daily_work_day WHERE employee_id = ? AND work_date = ? AND id != ?"
        }
        val args = if (excludingId == null) {
            arrayOf(employeeId, workDate)
        } else {
            arrayOf(employeeId, workDate, excludingId)
        }
        db.rawQuery(sql, args).use { c ->
            return c.moveToFirst()
        }
    }

    private fun parseIsoDate(value: String): String = try {
        LocalDate.parse(value.trim()).toString()
    } catch (e: Exception) {
        throw IllegalArgumentException("Data inválida.")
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

    // ----- Outbox and sync metadata -----

    data class PendingOp(
        @JvmField val seq: Long,
        @JvmField val opId: String,
        @JvmField val entityType: String,
        @JvmField val entityId: String,
        @JvmField val operation: String,
        @JvmField val fieldKeys: List<String>,
        @JvmField val payload: JSONObject,
        @JvmField val baseRevision: Long,
        @JvmField val status: String,
        @JvmField val conflictJson: String?
    )

    data class ConflictInfo(
        @JvmField val kind: String,
        @JvmField val message: String,
        @JvmField val serverRevision: Long,
        @JvmField val serverRow: JSONObject?,
        @JvmField val serverDeleted: Boolean,
        @JvmField val conflictingFields: List<String>
    )

    fun listPushableOps(): List<PendingOp> = queryPendingOps(
        "SELECT * FROM pending_op p WHERE p.status = 'PENDING' AND NOT EXISTS (" +
            "SELECT 1 FROM pending_op c WHERE c.entity_type = p.entity_type " +
            "AND c.entity_id = p.entity_id AND c.status = 'CONFLICT' AND c.seq < p.seq) " +
            "ORDER BY p.seq"
    )

    fun listConflicts(): List<PendingOp> = queryPendingOps(
        "SELECT * FROM pending_op WHERE status = 'CONFLICT' ORDER BY seq"
    )

    fun listPendingOps(): List<PendingOp> = queryPendingOps("SELECT * FROM pending_op ORDER BY seq")

    private fun queryPendingOps(sql: String): List<PendingOp> {
        val result = ArrayList<PendingOp>()
        helper.readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val keys = ArrayList<String>()
                val arr = JSONArray(c.getString(5))
                for (i in 0 until arr.length()) keys.add(arr.getString(i))
                result.add(
                    PendingOp(
                        c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                        keys, JSONObject(c.getString(6)), c.getLong(7), c.getString(8),
                        if (c.isNull(9)) null else c.getString(9)
                    )
                )
            }
        }
        return result
    }

    fun countPendingOps(): Int {
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM pending_op WHERE status = 'PENDING'", null
        ).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun countConflicts(): Int {
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM pending_op WHERE status = 'CONFLICT'", null
        ).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun parseConflict(op: PendingOp): ConflictInfo? {
        val raw = op.conflictJson ?: return null
        return try {
            val root = JSONObject(raw)
            val obj = root.optJSONObject("conflict") ?: root
            val fields = ArrayList<String>()
            val arr = obj.optJSONArray("conflicting_fields") ?: JSONArray()
            for (i in 0 until arr.length()) fields.add(arr.getString(i))
            ConflictInfo(
                obj.optString("kind", "overlap"),
                obj.optString("message", ""),
                obj.optLong("server_revision", 0),
                obj.optJSONObject("server_row"),
                obj.optBoolean("server_deleted", false),
                fields
            )
        } catch (e: Exception) {
            null
        }
    }

    fun markOpAccepted(op: PendingOp, newRevision: Long) {
        inTx { db ->
            db.delete("pending_op", "seq = ?", arrayOf(op.seq.toString()))
            if ("delete" == op.operation) {
                upsertTombstoneRevision(db, op.entityType, op.entityId, newRevision)
            } else {
                updateEntityRevision(db, op.entityType, op.entityId, newRevision)
            }
            val later = ArrayList<Long>()
            db.rawQuery(
                "SELECT seq FROM pending_op WHERE entity_type = ? AND entity_id = ? AND seq > ? AND status = 'PENDING'",
                arrayOf(op.entityType, op.entityId, op.seq.toString())
            ).use { c -> while (c.moveToNext()) later.add(c.getLong(0)) }
            for (seq in later) {
                db.update(
                    "pending_op",
                    ContentValues().apply { put("base_revision", newRevision) },
                    "seq = ?",
                    arrayOf(seq.toString())
                )
            }
        }
    }

    fun markOpConflict(op: PendingOp, conflictJson: String) {
        inTx { db ->
            db.update(
                "pending_op",
                ContentValues().apply {
                    put("status", "CONFLICT")
                    put("conflict_json", conflictJson)
                },
                "seq = ?",
                arrayOf(op.seq.toString())
            )
        }
    }

    fun resolveConflictKeepLocal(op: PendingOp): Boolean = inTx { db ->
        val conflict = parseConflict(op) ?: return@inTx false
        val updated = db.update(
            "pending_op",
            ContentValues().apply {
                put("status", "PENDING")
                put("base_revision", conflict.serverRevision)
                putNull("conflict_json")
            },
            "seq = ?",
            arrayOf(op.seq.toString())
        )
        updated == 1
    }

    fun resolveConflictKeepRemote(op: PendingOp): Boolean = inTx { db ->
        val conflict = parseConflict(op) ?: return@inTx false
        db.delete("pending_op", "seq = ?", arrayOf(op.seq.toString()))
        db.delete(
            "pending_op",
            "entity_type = ? AND entity_id = ? AND seq > ?",
            arrayOf(op.entityType, op.entityId, op.seq.toString())
        )
        if (conflict.serverRow != null) {
            applyRemoteRow(db, op.entityType, op.entityId, conflict.serverRow)
        } else if (conflict.serverDeleted) {
            applyRemoteTombstone(db, op.entityType, op.entityId, conflict.serverRevision)
        } else {
            removeLocalEntityIfUnsynced(db, op.entityType, op.entityId)
        }
        true
    }

    fun getSyncMeta(key: String): String? {
        helper.readableDatabase.rawQuery("SELECT value FROM sync_meta WHERE key = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun setSyncMeta(key: String, value: String) {
        inTx { db ->
            val values = ContentValues().apply {
                put("key", key)
                put("value", value)
            }
            if (db.update("sync_meta", values, "key = ?", arrayOf(key)) == 0) {
                db.insertOrThrow("sync_meta", null, values)
            }
        }
    }

    fun hasExistingUserData(): Boolean {
        if (countRows("employee") > 1) return true
        val profiles = listEmployees()
        if (profiles.any {
                it.personName.isNotBlank() || it.firstExpectedCents > 0 || it.secondExpectedCents > 0 ||
                    it.transportDailyCents > 0 || it.dailyRateCents > 0
            }) return true
        return countRows("installment") > 0 || countRows("daily_work_day") > 0 ||
            countRows("daily_payment") > 0 || countRows("receipt") > 0
    }

    private fun countRows(table: String): Int {
        helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    // ----- Snapshot / pull application -----

    fun exportSnapshotJson(): JSONObject {
        val root = JSONObject()
        root.put("employees", tableRows("employee", "rowid"))
        root.put("installments", tableRows("installment", "id"))
        root.put("absences", absenceRows())
        root.put("dailyWorkDays", tableRows("daily_work_day", "id"))
        root.put("dailyPayments", dailyPaymentRows())
        val receipts = JSONArray()
        helper.readableDatabase.rawQuery("SELECT * FROM receipt ORDER BY id", null).use { c ->
            while (c.moveToNext()) {
                val row = cursorRow(c)
                row.remove("blob_state")
                receipts.put(row)
            }
        }
        root.put("receipts", receipts)
        root.put("reminders", tableRows("reminder", "id"))
        return root
    }

    private fun tableRows(table: String, orderBy: String): JSONArray {
        val arr = JSONArray()
        helper.readableDatabase.rawQuery("SELECT * FROM $table ORDER BY $orderBy", null).use { c ->
            while (c.moveToNext()) arr.put(cursorRow(c))
        }
        return arr
    }

    private fun absenceRows(): JSONArray {
        val arr = JSONArray()
        helper.readableDatabase.rawQuery(
            "SELECT installment_id, absence_date, created_at, revision FROM installment_absence " +
                "ORDER BY installment_id, absence_date",
            null
        ).use { c ->
            while (c.moveToNext()) {
                arr.put(
                    JSONObject()
                        .put("id", absenceEntityId(c.getString(0), c.getString(1)))
                        .put("installment_id", c.getString(0))
                        .put("absence_date", c.getString(1))
                        .put("created_at", c.getString(2))
                        .put("revision", c.getLong(3))
                )
            }
        }
        return arr
    }

    private fun dailyPaymentRows(): JSONArray {
        val arr = JSONArray()
        val db = helper.readableDatabase
        db.rawQuery("SELECT * FROM daily_payment ORDER BY id", null).use { c ->
            while (c.moveToNext()) {
                val row = cursorRow(c)
                val dayIds = JSONArray()
                db.rawQuery(
                    "SELECT work_day_id FROM daily_payment_day WHERE payment_id = ? ORDER BY work_day_id",
                    arrayOf(c.getString(c.getColumnIndexOrThrow("id")))
                ).use { links ->
                    while (links.moveToNext()) dayIds.put(links.getString(0))
                }
                row.put("day_ids", dayIds)
                arr.put(row)
            }
        }
        return arr
    }

    fun applyPulled(root: JSONObject): Long {
        return inTx { db ->
            val latest = root.optLong("latestRevision", root.optLong("revision", 0))
            applyRows(db, root.optJSONArray("employees"), "employee")
            applyRows(db, root.optJSONArray("dailyWorkDays"), "daily_work_day")
            applyRows(db, root.optJSONArray("installments"), "installment")
            applyRows(db, root.optJSONArray("absences"), "absence")
            applyRows(db, root.optJSONArray("dailyPayments"), "daily_payment")
            applyRows(db, root.optJSONArray("receipts"), "receipt")
            applyRows(db, root.optJSONArray("reminders"), "reminder")
            applyTombstones(db, root.optJSONArray("tombstones"))
            setSyncMetaInTx(db, "pull_cursor", latest.toString())
            latest
        }
    }

    fun replaceWithSnapshot(root: JSONObject) {
        inTx { db ->
            db.execSQL("DELETE FROM daily_payment_day")
            db.execSQL("DELETE FROM receipt")
            db.execSQL("DELETE FROM reminder")
            db.execSQL("DELETE FROM installment_absence")
            db.execSQL("DELETE FROM daily_payment")
            db.execSQL("DELETE FROM daily_work_day")
            db.execSQL("DELETE FROM installment")
            db.execSQL("DELETE FROM sync_tombstone")
            db.execSQL("DELETE FROM pending_op")
            db.execSQL("DELETE FROM sync_meta")
            db.execSQL("DELETE FROM employee")
            applyRows(db, root.optJSONArray("employees"), "employee")
            applyRows(db, root.optJSONArray("dailyWorkDays"), "daily_work_day")
            applyRows(db, root.optJSONArray("installments"), "installment")
            applyRows(db, root.optJSONArray("absences"), "absence")
            applyRows(db, root.optJSONArray("dailyPayments"), "daily_payment")
            applyRows(db, root.optJSONArray("receipts"), "receipt")
            applyRows(db, root.optJSONArray("reminders"), "reminder")
            applyTombstones(db, root.optJSONArray("tombstones"))
            val latest = root.optLong("latestRevision", root.optLong("revision", 0))
            setSyncMetaInTx(db, "pull_cursor", latest.toString())
            val first = firstEmployeeId()
            if (first != null) {
                statePreferences.edit().putString(SalaryDbHelper.KEY_SELECTED_EMPLOYEE, first).apply()
            }
        }
    }

    private fun applyRows(db: SQLiteDatabase, rows: JSONArray?, type: String) {
        if (rows == null) return
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            when (type) {
                "absence" -> {
                    val installmentId = row.getString("installment_id")
                    val date = row.getString("absence_date")
                    applyRemoteRow(db, "absence", absenceEntityId(installmentId, date), row)
                }
                else -> {
                    val id = row.optString("id", "")
                    if (id.isNotEmpty()) applyRemoteRow(db, type, id, row)
                }
            }
        }
    }

    private fun applyTombstones(db: SQLiteDatabase, tombstones: JSONArray?) {
        if (tombstones == null) return
        for (i in 0 until tombstones.length()) {
            val row = tombstones.optJSONObject(i) ?: continue
            applyRemoteTombstone(
                db, row.getString("entity_type"), row.getString("entity_id"), row.optLong("revision", 0)
            )
        }
    }

    private fun applyRemoteRow(db: SQLiteDatabase, type: String, entityId: String, row: JSONObject) {
        val revision = row.optLong("revision", 0)
        when (type) {
            "employee" -> {
                val values = ContentValues()
                values.put("id", row.getString("id"))
                values.put("person_name", row.optString("person_name", ""))
                values.put("first_expected_cents", row.optLong("first_expected_cents", 0))
                values.put("second_expected_cents", row.optLong("second_expected_cents", 0))
                values.put("transport_daily_cents", row.optLong("transport_daily_cents", 0))
                values.put("reminder_hour", row.optInt("reminder_hour", 9))
                values.put("reminder_minute", row.optInt("reminder_minute", 0))
                values.put("calendar_dataset_id", row.optString("calendar_dataset_id", "manaus-2027"))
                values.put("calendar_version", row.optInt("calendar_version", 1))
                values.put("work_mode", row.optString("work_mode", WorkMode.MONTHLY))
                values.put("daily_rate_cents", row.optLong("daily_rate_cents", 0))
                values.put("created_at", row.optString("created_at", ""))
                values.put("updated_at", row.optString("updated_at", ""))
                values.put("revision", revision)
                upsertRow(db, "employee", values, "id = ?", arrayOf(row.getString("id")))
            }
            "installment" -> {
                val values = ContentValues()
                values.put("id", row.getString("id"))
                values.put("employee_id", row.getString("employee_id"))
                values.put("year", row.getInt("year"))
                values.put("month", row.getInt("month"))
                values.put("sequence", row.getInt("sequence"))
                values.put("nominal_date", row.getString("nominal_date"))
                values.put("due_date", row.getString("due_date"))
                values.put("expected_cents", row.getLong("expected_cents"))
                values.put("status", row.getString("status"))
                putNullableLong(values, "actual_cents", row, "actual_cents")
                putNullableString(values, "received_date", row, "received_date")
                values.put("calendar_dataset_id", row.getString("calendar_dataset_id"))
                values.put("calendar_version", row.getInt("calendar_version"))
                putNullableString(values, "transport_week_start", row, "transport_week_start")
                values.put("transport_week_business_days", row.optInt("transport_week_business_days", 0))
                values.put("transport_daily_cents", row.optLong("transport_daily_cents", 0))
                values.put("created_at", row.optString("created_at", ""))
                values.put("updated_at", row.optString("updated_at", ""))
                values.put("revision", revision)
                upsertRow(db, "installment", values, "id = ?", arrayOf(row.getString("id")))
            }
            "absence" -> {
                val installmentId = row.getString("installment_id")
                val date = row.getString("absence_date")
                val values = ContentValues()
                values.put("installment_id", installmentId)
                values.put("absence_date", date)
                values.put("created_at", row.optString("created_at", ""))
                values.put("revision", revision)
                upsertRow(
                    db, "installment_absence", values,
                    "installment_id = ? AND absence_date = ?", arrayOf(installmentId, date)
                )
            }
            "daily_work_day" -> {
                val values = ContentValues()
                values.put("id", row.getString("id"))
                values.put("employee_id", row.getString("employee_id"))
                values.put("work_date", row.getString("work_date"))
                values.put("status", row.getString("status"))
                values.put("daily_rate_cents", row.getLong("daily_rate_cents"))
                values.put("transport_daily_cents", row.optLong("transport_daily_cents", 0))
                values.put("created_at", row.optString("created_at", ""))
                values.put("updated_at", row.optString("updated_at", ""))
                values.put("revision", revision)
                upsertRow(db, "daily_work_day", values, "id = ?", arrayOf(row.getString("id")))
            }
            "daily_payment" -> {
                val paymentId = row.getString("id")
                val values = ContentValues()
                values.put("id", paymentId)
                values.put("employee_id", row.getString("employee_id"))
                values.put("actual_cents", row.getLong("actual_cents"))
                values.put("received_date", row.getString("received_date"))
                values.put("created_at", row.optString("created_at", ""))
                values.put("updated_at", row.optString("updated_at", ""))
                values.put("revision", revision)
                upsertRow(db, "daily_payment", values, "id = ?", arrayOf(paymentId))
                db.delete("daily_payment_day", "payment_id = ?", arrayOf(paymentId))
                val dayIds = row.optJSONArray("day_ids") ?: JSONArray()
                for (i in 0 until dayIds.length()) {
                    val dayId = dayIds.getString(i)
                    val link = ContentValues()
                    link.put("payment_id", paymentId)
                    link.put("work_day_id", dayId)
                    db.insertWithOnConflict("daily_payment_day", null, link, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            "receipt" -> {
                val receiptId = row.getString("id")
                val relative = row.getString("relative_path")
                val dir = File(appContext.filesDir, "receipts")
                val file = File(dir, relative)
                val exists = file.parentFile == dir && file.isFile
                val values = ContentValues()
                values.put("id", receiptId)
                putNullableString(values, "installment_id", row, "installment_id")
                putNullableString(values, "daily_payment_id", row, "daily_payment_id")
                values.put("display_name", row.getString("display_name"))
                values.put("mime_type", row.getString("mime_type"))
                values.put("relative_path", relative)
                values.put("size_bytes", row.getLong("size_bytes"))
                values.put("content_sha256", row.optString("content_sha256", ""))
                values.put("blob_state", if (exists) "LOCAL" else "MISSING")
                values.put("created_at", row.optString("created_at", ""))
                values.put("revision", revision)
                upsertRow(db, "receipt", values, "id = ?", arrayOf(receiptId))
            }
            "reminder" -> {
                val values = ContentValues()
                values.put("id", row.getString("id"))
                values.put("installment_id", row.getString("installment_id"))
                values.put("kind", row.getString("kind"))
                values.put("trigger_at", row.getString("trigger_at"))
                values.put("enabled", row.optInt("enabled", 0))
                values.put("revision", revision)
                upsertRow(db, "reminder", values, "id = ?", arrayOf(row.getString("id")))
            }
        }
        db.delete("sync_tombstone", "entity_type = ? AND entity_id = ?", arrayOf(type, entityId))
    }

    private fun applyRemoteTombstone(db: SQLiteDatabase, type: String, entityId: String, revision: Long) {
        when (type) {
            "employee" -> db.delete("employee", "id = ?", arrayOf(entityId))
            "installment" -> db.delete("installment", "id = ?", arrayOf(entityId))
            "absence" -> {
                val sep = entityId.indexOf(':')
                if (sep > 0) {
                    db.delete(
                        "installment_absence", "installment_id = ? AND absence_date = ?",
                        arrayOf(entityId.substring(0, sep), entityId.substring(sep + 1))
                    )
                }
            }
            "daily_work_day" -> db.delete("daily_work_day", "id = ?", arrayOf(entityId))
            "daily_payment" -> db.delete("daily_payment", "id = ?", arrayOf(entityId))
            "receipt" -> {
                val row = rowJson(db, "receipt", "id = ?", arrayOf(entityId))
                if (row != null) {
                    val relative = row.optString("relative_path", "")
                    if (relative.isNotEmpty()) {
                        val dir = File(appContext.filesDir, "receipts")
                        val file = File(dir, relative)
                        if (file.parentFile == dir && file.isFile) file.delete()
                    }
                }
                db.delete("receipt", "id = ?", arrayOf(entityId))
            }
            "reminder" -> db.delete("reminder", "id = ?", arrayOf(entityId))
        }
        val values = ContentValues()
        values.put("entity_type", type)
        values.put("entity_id", entityId)
        values.put("revision", revision)
        db.insertWithOnConflict("sync_tombstone", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun removeLocalEntityIfUnsynced(db: SQLiteDatabase, type: String, entityId: String) {
        when (type) {
            "absence" -> applyRemoteTombstone(db, type, entityId, 0)
            "receipt" -> applyRemoteTombstone(db, type, entityId, 0)
            "daily_work_day" -> db.delete("daily_work_day", "id = ?", arrayOf(entityId))
            "daily_payment" -> db.delete("daily_payment", "id = ?", arrayOf(entityId))
            "reminder" -> db.delete("reminder", "id = ?", arrayOf(entityId))
            "employee" -> db.delete("employee", "id = ?", arrayOf(entityId))
            "installment" -> db.delete("installment", "id = ?", arrayOf(entityId))
        }
    }

    private fun updateEntityRevision(db: SQLiteDatabase, type: String, entityId: String, revision: Long) {
        val values = ContentValues().apply { put("revision", revision) }
        when (type) {
            "employee" -> db.update("employee", values, "id = ?", arrayOf(entityId))
            "installment" -> db.update("installment", values, "id = ?", arrayOf(entityId))
            "absence" -> {
                val sep = entityId.indexOf(':')
                if (sep > 0) {
                    db.update(
                        "installment_absence", values,
                        "installment_id = ? AND absence_date = ?",
                        arrayOf(entityId.substring(0, sep), entityId.substring(sep + 1))
                    )
                }
            }
            "daily_work_day" -> db.update("daily_work_day", values, "id = ?", arrayOf(entityId))
            "daily_payment" -> db.update("daily_payment", values, "id = ?", arrayOf(entityId))
            "receipt" -> db.update("receipt", values, "id = ?", arrayOf(entityId))
            "reminder" -> db.update("reminder", values, "id = ?", arrayOf(entityId))
        }
        if (type != "absence") {
            // A successful upsert clears any stale local tombstone for this identity.
            db.delete("sync_tombstone", "entity_type = ? AND entity_id = ?", arrayOf(type, entityId))
        } else {
            db.delete("sync_tombstone", "entity_type = ? AND entity_id = ?", arrayOf(type, entityId))
        }
    }

    private fun upsertRow(
        db: SQLiteDatabase,
        table: String,
        values: ContentValues,
        where: String,
        args: Array<String>
    ) {
        val updated = db.update(table, values, where, args)
        if (updated == 0) db.insertOrThrow(table, null, values)
    }

    private fun setSyncMetaInTx(db: SQLiteDatabase, key: String, value: String) {
        val values = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        if (db.update("sync_meta", values, "key = ?", arrayOf(key)) == 0) {
            db.insertOrThrow("sync_meta", null, values)
        }
    }

    // ----- Capture helpers -----

    private fun enqueueUpsert(
        db: SQLiteDatabase,
        entityType: String,
        entityId: String,
        payload: JSONObject,
        fieldKeys: List<String>,
        baseRevision: Long
    ) {
        if (!recordingEnabled || fieldKeys.isEmpty()) return
        val values = ContentValues()
        values.put("op_id", UUID.randomUUID().toString())
        values.put("entity_type", entityType)
        values.put("entity_id", entityId)
        values.put("operation", "upsert")
        values.put("field_keys", JSONArray(fieldKeys).toString())
        values.put("payload", payload.toString())
        values.put("base_revision", baseRevision)
        values.put("status", "PENDING")
        db.insertOrThrow("pending_op", null, values)
    }

    private fun enqueueDelete(
        db: SQLiteDatabase,
        entityType: String,
        entityId: String,
        baseRevision: Long
    ) {
        if (!recordingEnabled) return
        val values = ContentValues()
        values.put("op_id", UUID.randomUUID().toString())
        values.put("entity_type", entityType)
        values.put("entity_id", entityId)
        values.put("operation", "delete")
        values.put("field_keys", JSONArray(listOf("*")).toString())
        values.put("payload", JSONObject().toString())
        values.put("base_revision", baseRevision)
        values.put("status", "PENDING")
        db.insertOrThrow("pending_op", null, values)
    }

    private fun insertTombstone(db: SQLiteDatabase, entityType: String, entityId: String) {
        val values = ContentValues()
        values.put("entity_type", entityType)
        values.put("entity_id", entityId)
        values.put("revision", 0)
        db.insertWithOnConflict("sync_tombstone", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun upsertTombstoneRevision(db: SQLiteDatabase, entityType: String, entityId: String, revision: Long) {
        val values = ContentValues()
        values.put("entity_type", entityType)
        values.put("entity_id", entityId)
        values.put("revision", revision)
        db.insertWithOnConflict("sync_tombstone", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun partialPayload(old: JSONObject, values: ContentValues): Pair<JSONObject, List<String>> {
        val payload = JSONObject()
        val keys = ArrayList<String>()
        for (key in values.keySet()) {
            val newValue = if (values.containsKey(key)) values.get(key) else null
            val oldValue = old.opt(key)
            if (sameValue(oldValue, newValue)) continue
            putJsonValue(payload, key, newValue)
            if (key !in META_FIELDS) keys.add(key)
        }
        return payload to keys
    }

    private fun copyWithout(row: JSONObject, excluded: Set<String>): JSONObject {
        val result = JSONObject()
        val iterator = row.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key !in excluded) result.put(key, row.opt(key))
        }
        return result
    }

    private fun fieldKeysOf(payload: JSONObject): List<String> {
        val keys = ArrayList<String>()
        val iterator = payload.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key !in META_FIELDS && key != "revision") keys.add(key)
        }
        return keys
    }

    private fun putJsonValue(target: JSONObject, key: String, value: Any?) {
        if (value == null) target.put(key, JSONObject.NULL) else target.put(key, value)
    }

    private fun sameValue(oldValue: Any?, newValue: Any?): Boolean {
        val oldIsNull = oldValue == null || oldValue == JSONObject.NULL
        val newIsNull = newValue == null
        if (oldIsNull || newIsNull) return oldIsNull && newIsNull
        if (oldValue is Number && newValue is Number) return oldValue.toLong() == newValue.toLong()
        return oldValue.toString() == newValue.toString()
    }

    private fun rowJson(
        db: SQLiteDatabase,
        table: String,
        where: String,
        args: Array<String>
    ): JSONObject? {
        db.rawQuery("SELECT * FROM $table WHERE $where LIMIT 1", args).use { c ->
            if (!c.moveToFirst()) return null
            return cursorRow(c)
        }
    }

    private fun cursorRow(c: Cursor): JSONObject {
        val obj = JSONObject()
        for (i in 0 until c.columnCount) {
            val name = c.getColumnName(i)
            when (c.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> obj.put(name, JSONObject.NULL)
                Cursor.FIELD_TYPE_INTEGER -> obj.put(name, c.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> obj.put(name, c.getDouble(i))
                else -> obj.put(name, c.getString(i))
            }
        }
        return obj
    }

    private fun putNullableString(values: ContentValues, key: String, row: JSONObject, jsonKey: String) {
        if (row.isNull(jsonKey)) values.putNull(key) else values.put(key, row.optString(jsonKey))
    }

    private fun putNullableLong(values: ContentValues, key: String, row: JSONObject, jsonKey: String) {
        if (row.isNull(jsonKey)) values.putNull(key) else values.put(key, row.optLong(jsonKey))
    }

    private fun absenceEntityId(installmentId: String, absenceDate: String): String =
        "$installmentId:$absenceDate"

    class ReminderRecord internal constructor(
        @JvmField val id: String,
        @JvmField val installmentId: String,
        @JvmField val kind: String,
        @JvmField val triggerAt: String
    )

    class ReceiptRecord internal constructor(
        @JvmField val id: String,
        @JvmField val installmentId: String?,
        @JvmField val dailyPaymentId: String?,
        @JvmField val displayName: String,
        @JvmField val mimeType: String,
        @JvmField val relativePath: String,
        @JvmField val sizeBytes: Long,
        @JvmField val contentSha256: String = "",
        @JvmField val blobState: String = "LOCAL"
    )

    override fun close() {
        helper.close()
    }

    companion object {
        val META_FIELDS = setOf("created_at", "updated_at", "revision")

        private const val EMPLOYEE_COLUMNS =
            "id, person_name, first_expected_cents, second_expected_cents, transport_daily_cents, " +
                "reminder_hour, reminder_minute, calendar_dataset_id, calendar_version, work_mode, daily_rate_cents"

        private const val INSTALLMENT_COLUMNS =
            "i.id, i.year, i.month, i.sequence, i.nominal_date, i.due_date, i.expected_cents, i.status, " +
                "i.actual_cents, i.received_date, i.calendar_dataset_id, i.calendar_version, " +
                "i.transport_week_start, i.transport_week_business_days, i.transport_daily_cents, " +
                "(SELECT COUNT(*) FROM installment_absence a WHERE a.installment_id = i.id), i.employee_id"

        private const val DAILY_DAY_SELECT =
            "SELECT d.id, d.work_date, d.status, d.daily_rate_cents, d.transport_daily_cents, " +
                "p.id, p.actual_cents, p.received_date, " +
                "(SELECT COUNT(*) FROM daily_payment_day x WHERE x.payment_id = p.id), d.employee_id " +
                "FROM daily_work_day d LEFT JOIN daily_payment_day l ON l.work_day_id = d.id " +
                "LEFT JOIN daily_payment p ON p.id = l.payment_id"

        private fun readInstallment(c: Cursor): Installment {
            val actual: Long? = if (c.isNull(8)) null else c.getLong(8)
            return Installment(
                c.getString(0), c.getInt(1), c.getInt(2), c.getInt(3),
                c.getString(4), c.getString(5), c.getLong(6), c.getString(7), actual,
                c.getString(9), c.getString(10), c.getInt(11),
                if (c.isNull(12)) null else c.getString(12), c.getInt(13), c.getLong(14),
                c.getInt(15), c.getString(16)
            )
        }
    }
}
