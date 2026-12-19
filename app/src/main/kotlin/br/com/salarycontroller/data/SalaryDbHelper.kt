package br.com.salarycontroller.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

class SalaryDbHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private val appContext: Context = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        // Upgrades copy/rebuild tables; enable enforcement after migration in onOpen.
        db.setForeignKeyConstraintsEnabled(false)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        createV5Tables(db)
        db.execSQL("INSERT INTO employee (id) VALUES (?)", arrayOf(UUID.randomUUID().toString()))
    }

    private fun createV5Tables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE employee (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "person_name TEXT NOT NULL DEFAULT ''," +
                "first_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(first_expected_cents >= 0)," +
                "second_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(second_expected_cents >= 0)," +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                "reminder_hour INTEGER NOT NULL DEFAULT 9 CHECK(reminder_hour BETWEEN 0 AND 23)," +
                "reminder_minute INTEGER NOT NULL DEFAULT 0 CHECK(reminder_minute BETWEEN 0 AND 59)," +
                "calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027'," +
                "calendar_version INTEGER NOT NULL DEFAULT 1," +
                "work_mode TEXT NOT NULL DEFAULT 'MONTHLY' CHECK(work_mode IN ('MONTHLY', 'DAILY'))," +
                "daily_rate_cents INTEGER NOT NULL DEFAULT 0 CHECK(daily_rate_cents >= 0)," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE installment (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "employee_id TEXT NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                "year INTEGER NOT NULL," +
                "month INTEGER NOT NULL CHECK(month BETWEEN 1 AND 12)," +
                "sequence INTEGER NOT NULL CHECK(sequence IN (1, 2))," +
                "nominal_date TEXT NOT NULL," +
                "due_date TEXT NOT NULL," +
                "expected_cents INTEGER NOT NULL CHECK(expected_cents >= 0)," +
                "status TEXT NOT NULL CHECK(status IN ('UNPAID', 'RECEIVED'))," +
                "actual_cents INTEGER CHECK(actual_cents IS NULL OR actual_cents >= 0)," +
                "received_date TEXT," +
                "calendar_dataset_id TEXT NOT NULL," +
                "calendar_version INTEGER NOT NULL," +
                "transport_week_start TEXT," +
                "transport_week_business_days INTEGER NOT NULL DEFAULT 0 CHECK(transport_week_business_days >= 0)," +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "UNIQUE(employee_id, year, month, sequence)" +
                ")"
        )
        db.execSQL("CREATE INDEX installment_due_idx ON installment(status, due_date)")
        db.execSQL(
            "CREATE TABLE receipt (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "installment_id TEXT REFERENCES installment(id) ON DELETE CASCADE," +
                "daily_payment_id TEXT REFERENCES daily_payment(id) ON DELETE CASCADE," +
                "display_name TEXT NOT NULL," +
                "mime_type TEXT NOT NULL," +
                "relative_path TEXT NOT NULL UNIQUE," +
                "size_bytes INTEGER NOT NULL CHECK(size_bytes >= 0)," +
                "content_sha256 TEXT NOT NULL DEFAULT ''," +
                "blob_state TEXT NOT NULL DEFAULT 'LOCAL' CHECK(blob_state IN ('LOCAL', 'MISSING', 'DOWNLOADING'))," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "CHECK((installment_id IS NULL) != (daily_payment_id IS NULL))" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE reminder (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE," +
                "kind TEXT NOT NULL CHECK(kind IN ('DAY_BEFORE', 'DUE_DATE'))," +
                "trigger_at TEXT NOT NULL," +
                "enabled INTEGER NOT NULL DEFAULT 1 CHECK(enabled IN (0, 1))," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "UNIQUE(installment_id, kind)" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE installment_absence (" +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE," +
                "absence_date TEXT NOT NULL," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "PRIMARY KEY(installment_id, absence_date)" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE daily_work_day (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "employee_id TEXT NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                "work_date TEXT NOT NULL," +
                "status TEXT NOT NULL CHECK(status IN ('PLANNED', 'WORKED', 'CANCELLED'))," +
                "daily_rate_cents INTEGER NOT NULL CHECK(daily_rate_cents >= 0)," +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "UNIQUE(employee_id, work_date)" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE daily_payment (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "employee_id TEXT NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                "actual_cents INTEGER NOT NULL CHECK(actual_cents >= 0)," +
                "received_date TEXT NOT NULL," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE daily_payment_day (" +
                "payment_id TEXT NOT NULL REFERENCES daily_payment(id) ON DELETE CASCADE," +
                "work_day_id TEXT NOT NULL UNIQUE REFERENCES daily_work_day(id) ON DELETE RESTRICT," +
                "PRIMARY KEY(payment_id, work_day_id)" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE sync_tombstone (" +
                "entity_type TEXT NOT NULL," +
                "entity_id TEXT NOT NULL," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "PRIMARY KEY(entity_type, entity_id)" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE pending_op (" +
                "seq INTEGER PRIMARY KEY AUTOINCREMENT," +
                "op_id TEXT NOT NULL UNIQUE," +
                "entity_type TEXT NOT NULL," +
                "entity_id TEXT NOT NULL," +
                "operation TEXT NOT NULL CHECK(operation IN ('upsert', 'delete'))," +
                "field_keys TEXT NOT NULL," +
                "payload TEXT NOT NULL," +
                "base_revision INTEGER NOT NULL DEFAULT 0," +
                "status TEXT NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING', 'CONFLICT', 'REJECTED'))," +
                "conflict_json TEXT," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE sync_meta (" +
                "key TEXT PRIMARY KEY NOT NULL," +
                "value TEXT NOT NULL" +
                ")"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE salary_profile ADD COLUMN transport_daily_cents INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE installment ADD COLUMN transport_week_start TEXT")
            db.execSQL("ALTER TABLE installment ADD COLUMN transport_week_business_days INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE installment ADD COLUMN transport_daily_cents INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                "CREATE TABLE installment_absence (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE," +
                    "absence_date TEXT NOT NULL," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "UNIQUE(installment_id, absence_date)" +
                    ")"
            )
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE salary_profile ADD COLUMN work_mode TEXT NOT NULL DEFAULT 'MONTHLY'")
            db.execSQL("ALTER TABLE salary_profile ADD COLUMN daily_rate_cents INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                "CREATE TABLE daily_work_day (" +
                    "id TEXT PRIMARY KEY NOT NULL," +
                    "work_date TEXT NOT NULL UNIQUE," +
                    "status TEXT NOT NULL CHECK(status IN ('PLANNED', 'WORKED', 'CANCELLED'))," +
                    "daily_rate_cents INTEGER NOT NULL CHECK(daily_rate_cents >= 0)," +
                    "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                    ")"
            )
            db.execSQL(
                "CREATE TABLE daily_payment (" +
                    "id TEXT PRIMARY KEY NOT NULL," +
                    "actual_cents INTEGER NOT NULL CHECK(actual_cents >= 0)," +
                    "received_date TEXT NOT NULL," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                    ")"
            )
            db.execSQL(
                "CREATE TABLE daily_payment_day (" +
                    "payment_id TEXT NOT NULL REFERENCES daily_payment(id) ON DELETE CASCADE," +
                    "work_day_id TEXT NOT NULL UNIQUE REFERENCES daily_work_day(id) ON DELETE RESTRICT," +
                    "PRIMARY KEY(payment_id, work_day_id)" +
                    ")"
            )
            db.execSQL("ALTER TABLE receipt RENAME TO receipt_legacy")
            db.execSQL(
                "CREATE TABLE receipt (" +
                    "id TEXT PRIMARY KEY NOT NULL," +
                    "installment_id TEXT REFERENCES installment(id) ON DELETE CASCADE," +
                    "daily_payment_id TEXT REFERENCES daily_payment(id) ON DELETE CASCADE," +
                    "display_name TEXT NOT NULL," +
                    "mime_type TEXT NOT NULL," +
                    "relative_path TEXT NOT NULL UNIQUE," +
                    "size_bytes INTEGER NOT NULL CHECK(size_bytes >= 0)," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "CHECK((installment_id IS NULL) != (daily_payment_id IS NULL))" +
                    ")"
            )
            db.execSQL(
                "INSERT INTO receipt (id, installment_id, daily_payment_id, display_name, mime_type, " +
                    "relative_path, size_bytes, created_at) " +
                    "SELECT id, installment_id, NULL, display_name, mime_type, relative_path, size_bytes, created_at " +
                    "FROM receipt_legacy"
            )
            db.execSQL("DROP TABLE receipt_legacy")
        }
        if (oldVersion < 4) {
            db.execSQL(
                "CREATE TABLE employee (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "person_name TEXT NOT NULL DEFAULT ''," +
                    "first_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(first_expected_cents >= 0)," +
                    "second_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(second_expected_cents >= 0)," +
                    "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                    "reminder_hour INTEGER NOT NULL DEFAULT 9 CHECK(reminder_hour BETWEEN 0 AND 23)," +
                    "reminder_minute INTEGER NOT NULL DEFAULT 0 CHECK(reminder_minute BETWEEN 0 AND 59)," +
                    "calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027'," +
                    "calendar_version INTEGER NOT NULL DEFAULT 1," +
                    "work_mode TEXT NOT NULL DEFAULT 'MONTHLY' CHECK(work_mode IN ('MONTHLY', 'DAILY'))," +
                    "daily_rate_cents INTEGER NOT NULL DEFAULT 0 CHECK(daily_rate_cents >= 0)," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                    ")"
            )
            db.execSQL(
                "INSERT INTO employee (id, person_name, first_expected_cents, second_expected_cents, " +
                    "transport_daily_cents, reminder_hour, reminder_minute, calendar_dataset_id, " +
                    "calendar_version, work_mode, daily_rate_cents, created_at, updated_at) " +
                    "SELECT id, person_name, first_expected_cents, second_expected_cents, " +
                    "transport_daily_cents, reminder_hour, reminder_minute, calendar_dataset_id, " +
                    "calendar_version, work_mode, daily_rate_cents, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP " +
                    "FROM salary_profile"
            )
            db.execSQL("DROP TABLE salary_profile")

            db.execSQL(
                "CREATE TABLE installment_v4 (" +
                    "id TEXT PRIMARY KEY NOT NULL," +
                    "employee_id INTEGER NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                    "year INTEGER NOT NULL," +
                    "month INTEGER NOT NULL CHECK(month BETWEEN 1 AND 12)," +
                    "sequence INTEGER NOT NULL CHECK(sequence IN (1, 2))," +
                    "nominal_date TEXT NOT NULL," +
                    "due_date TEXT NOT NULL," +
                    "expected_cents INTEGER NOT NULL CHECK(expected_cents >= 0)," +
                    "status TEXT NOT NULL CHECK(status IN ('UNPAID', 'RECEIVED'))," +
                    "actual_cents INTEGER CHECK(actual_cents IS NULL OR actual_cents >= 0)," +
                    "received_date TEXT," +
                    "calendar_dataset_id TEXT NOT NULL," +
                    "calendar_version INTEGER NOT NULL," +
                    "transport_week_start TEXT," +
                    "transport_week_business_days INTEGER NOT NULL DEFAULT 0 CHECK(transport_week_business_days >= 0)," +
                    "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "UNIQUE(employee_id, year, month, sequence)" +
                    ")"
            )
            db.execSQL(
                "INSERT INTO installment_v4 (id, employee_id, year, month, sequence, nominal_date, due_date, " +
                    "expected_cents, status, actual_cents, received_date, calendar_dataset_id, calendar_version, " +
                    "transport_week_start, transport_week_business_days, transport_daily_cents, created_at, updated_at) " +
                    "SELECT id, 1, year, month, sequence, nominal_date, due_date, expected_cents, status, actual_cents, " +
                    "received_date, calendar_dataset_id, calendar_version, transport_week_start, " +
                    "transport_week_business_days, transport_daily_cents, created_at, updated_at FROM installment"
            )
            db.execSQL("DROP TABLE installment")
            db.execSQL("ALTER TABLE installment_v4 RENAME TO installment")
            db.execSQL("CREATE INDEX installment_due_idx ON installment(status, due_date)")

            db.execSQL(
                "CREATE TABLE daily_work_day_v4 (" +
                    "id TEXT PRIMARY KEY NOT NULL," +
                    "employee_id INTEGER NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                    "work_date TEXT NOT NULL," +
                    "status TEXT NOT NULL CHECK(status IN ('PLANNED', 'WORKED', 'CANCELLED'))," +
                    "daily_rate_cents INTEGER NOT NULL CHECK(daily_rate_cents >= 0)," +
                    "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "UNIQUE(employee_id, work_date)" +
                    ")"
            )
            db.execSQL(
                "INSERT INTO daily_work_day_v4 (id, employee_id, work_date, status, daily_rate_cents, " +
                    "transport_daily_cents, created_at, updated_at) " +
                    "SELECT id, 1, work_date, status, daily_rate_cents, transport_daily_cents, created_at, updated_at " +
                    "FROM daily_work_day"
            )
            db.execSQL("DROP TABLE daily_work_day")
            db.execSQL("ALTER TABLE daily_work_day_v4 RENAME TO daily_work_day")

            db.execSQL(
                "CREATE TABLE daily_payment_v4 (" +
                    "id TEXT PRIMARY KEY NOT NULL," +
                    "employee_id INTEGER NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                    "actual_cents INTEGER NOT NULL CHECK(actual_cents >= 0)," +
                    "received_date TEXT NOT NULL," +
                    "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                    ")"
            )
            db.execSQL(
                "INSERT INTO daily_payment_v4 (id, employee_id, actual_cents, received_date, created_at, updated_at) " +
                    "SELECT id, 1, actual_cents, received_date, created_at, updated_at FROM daily_payment"
            )
            db.execSQL("DROP TABLE daily_payment")
            db.execSQL("ALTER TABLE daily_payment_v4 RENAME TO daily_payment")
        }
        if (oldVersion < 5) {
            migrateV4ToV5(db)
        }
    }

    private fun migrateV4ToV5(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE employee_v5 (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "person_name TEXT NOT NULL DEFAULT ''," +
                "first_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(first_expected_cents >= 0)," +
                "second_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(second_expected_cents >= 0)," +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                "reminder_hour INTEGER NOT NULL DEFAULT 9 CHECK(reminder_hour BETWEEN 0 AND 23)," +
                "reminder_minute INTEGER NOT NULL DEFAULT 0 CHECK(reminder_minute BETWEEN 0 AND 59)," +
                "calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027'," +
                "calendar_version INTEGER NOT NULL DEFAULT 1," +
                "work_mode TEXT NOT NULL DEFAULT 'MONTHLY' CHECK(work_mode IN ('MONTHLY', 'DAILY'))," +
                "daily_rate_cents INTEGER NOT NULL DEFAULT 0 CHECK(daily_rate_cents >= 0)," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0" +
                ")"
        )
        val employeeMap = HashMap<Long, String>()
        db.rawQuery(
            "SELECT id, person_name, first_expected_cents, second_expected_cents, transport_daily_cents, " +
                "reminder_hour, reminder_minute, calendar_dataset_id, calendar_version, work_mode, " +
                "daily_rate_cents, created_at, updated_at FROM employee ORDER BY id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val oldId = c.getLong(0)
                val newId = UUID.randomUUID().toString()
                employeeMap[oldId] = newId
                val values = ContentValues()
                values.put("id", newId)
                values.put("person_name", c.getString(1))
                values.put("first_expected_cents", c.getLong(2))
                values.put("second_expected_cents", c.getLong(3))
                values.put("transport_daily_cents", c.getLong(4))
                values.put("reminder_hour", c.getInt(5))
                values.put("reminder_minute", c.getInt(6))
                values.put("calendar_dataset_id", c.getString(7))
                values.put("calendar_version", c.getInt(8))
                values.put("work_mode", c.getString(9))
                values.put("daily_rate_cents", c.getLong(10))
                values.put("created_at", c.getString(11))
                values.put("updated_at", c.getString(12))
                db.insertOrThrow("employee_v5", null, values)
            }
        }
        if (employeeMap.isEmpty()) {
            val newId = UUID.randomUUID().toString()
            employeeMap[1L] = newId
            db.execSQL("INSERT INTO employee_v5 (id) VALUES (?)", arrayOf(newId))
        }
        val firstEmployeeId = employeeMap.values.first()

        db.execSQL(
            "CREATE TABLE installment_v5 (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "employee_id TEXT NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                "year INTEGER NOT NULL," +
                "month INTEGER NOT NULL CHECK(month BETWEEN 1 AND 12)," +
                "sequence INTEGER NOT NULL CHECK(sequence IN (1, 2))," +
                "nominal_date TEXT NOT NULL," +
                "due_date TEXT NOT NULL," +
                "expected_cents INTEGER NOT NULL CHECK(expected_cents >= 0)," +
                "status TEXT NOT NULL CHECK(status IN ('UNPAID', 'RECEIVED'))," +
                "actual_cents INTEGER CHECK(actual_cents IS NULL OR actual_cents >= 0)," +
                "received_date TEXT," +
                "calendar_dataset_id TEXT NOT NULL," +
                "calendar_version INTEGER NOT NULL," +
                "transport_week_start TEXT," +
                "transport_week_business_days INTEGER NOT NULL DEFAULT 0 CHECK(transport_week_business_days >= 0)," +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "UNIQUE(employee_id, year, month, sequence)" +
                ")"
        )
        val installmentMap = HashMap<String, String>()
        db.rawQuery(
            "SELECT id, employee_id, year, month, sequence, nominal_date, due_date, expected_cents, status, " +
                "actual_cents, received_date, calendar_dataset_id, calendar_version, transport_week_start, " +
                "transport_week_business_days, transport_daily_cents, created_at, updated_at " +
                "FROM installment ORDER BY id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val oldId = c.getString(0)
                val oldEmployeeId = c.getLong(1)
                val employeeId = employeeMap[oldEmployeeId] ?: firstEmployeeId
                val year = c.getInt(2)
                val month = c.getInt(3)
                val sequence = c.getInt(4)
                val newId = installmentId(employeeId, year, month, sequence)
                installmentMap[oldId] = newId
                val values = ContentValues()
                values.put("id", newId)
                values.put("employee_id", employeeId)
                values.put("year", year)
                values.put("month", month)
                values.put("sequence", sequence)
                values.put("nominal_date", c.getString(5))
                values.put("due_date", c.getString(6))
                values.put("expected_cents", c.getLong(7))
                values.put("status", c.getString(8))
                if (c.isNull(9)) values.putNull("actual_cents") else values.put("actual_cents", c.getLong(9))
                if (c.isNull(10)) values.putNull("received_date") else values.put("received_date", c.getString(10))
                values.put("calendar_dataset_id", c.getString(11))
                values.put("calendar_version", c.getInt(12))
                if (c.isNull(13)) values.putNull("transport_week_start") else values.put("transport_week_start", c.getString(13))
                values.put("transport_week_business_days", c.getInt(14))
                values.put("transport_daily_cents", c.getLong(15))
                values.put("created_at", c.getString(16))
                values.put("updated_at", c.getString(17))
                db.insertOrThrow("installment_v5", null, values)
            }
        }

        db.execSQL(
            "CREATE TABLE receipt_v5 (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "installment_id TEXT REFERENCES installment(id) ON DELETE CASCADE," +
                "daily_payment_id TEXT REFERENCES daily_payment(id) ON DELETE CASCADE," +
                "display_name TEXT NOT NULL," +
                "mime_type TEXT NOT NULL," +
                "relative_path TEXT NOT NULL UNIQUE," +
                "size_bytes INTEGER NOT NULL CHECK(size_bytes >= 0)," +
                "content_sha256 TEXT NOT NULL DEFAULT ''," +
                "blob_state TEXT NOT NULL DEFAULT 'LOCAL' CHECK(blob_state IN ('LOCAL', 'MISSING', 'DOWNLOADING'))," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "CHECK((installment_id IS NULL) != (daily_payment_id IS NULL))" +
                ")"
        )
        db.rawQuery(
            "SELECT id, installment_id, daily_payment_id, display_name, mime_type, relative_path, size_bytes, " +
                "created_at FROM receipt ORDER BY id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val values = ContentValues()
                values.put("id", c.getString(0))
                if (c.isNull(1)) values.putNull("installment_id") else values.put(
                    "installment_id", installmentMap[c.getString(1)] ?: c.getString(1)
                )
                if (c.isNull(2)) values.putNull("daily_payment_id") else values.put("daily_payment_id", c.getString(2))
                values.put("display_name", c.getString(3))
                values.put("mime_type", c.getString(4))
                values.put("relative_path", c.getString(5))
                values.put("size_bytes", c.getLong(6))
                values.put("content_sha256", "")
                values.put("blob_state", "LOCAL")
                values.put("created_at", c.getString(7))
                db.insertOrThrow("receipt_v5", null, values)
            }
        }

        db.execSQL(
            "CREATE TABLE reminder_v5 (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE," +
                "kind TEXT NOT NULL CHECK(kind IN ('DAY_BEFORE', 'DUE_DATE'))," +
                "trigger_at TEXT NOT NULL," +
                "enabled INTEGER NOT NULL DEFAULT 1 CHECK(enabled IN (0, 1))," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "UNIQUE(installment_id, kind)" +
                ")"
        )
        db.rawQuery(
            "SELECT id, installment_id, kind, trigger_at, enabled FROM reminder ORDER BY id", null
        ).use { c ->
            while (c.moveToNext()) {
                val oldInstallment = c.getString(1)
                val values = ContentValues()
                values.put("id", c.getString(0))
                values.put("installment_id", installmentMap[oldInstallment] ?: oldInstallment)
                values.put("kind", c.getString(2))
                values.put("trigger_at", c.getString(3))
                values.put("enabled", c.getInt(4))
                db.insertOrThrow("reminder_v5", null, values)
            }
        }

        db.execSQL(
            "CREATE TABLE installment_absence_v5 (" +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE," +
                "absence_date TEXT NOT NULL," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "PRIMARY KEY(installment_id, absence_date)" +
                ")"
        )
        db.rawQuery(
            "SELECT installment_id, absence_date, created_at FROM installment_absence ORDER BY id", null
        ).use { c ->
            while (c.moveToNext()) {
                val oldInstallment = c.getString(0)
                val values = ContentValues()
                values.put("installment_id", installmentMap[oldInstallment] ?: oldInstallment)
                values.put("absence_date", c.getString(1))
                values.put("created_at", c.getString(2))
                db.insertOrThrow("installment_absence_v5", null, values)
            }
        }

        db.execSQL(
            "CREATE TABLE daily_work_day_v5 (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "employee_id TEXT NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                "work_date TEXT NOT NULL," +
                "status TEXT NOT NULL CHECK(status IN ('PLANNED', 'WORKED', 'CANCELLED'))," +
                "daily_rate_cents INTEGER NOT NULL CHECK(daily_rate_cents >= 0)," +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "UNIQUE(employee_id, work_date)" +
                ")"
        )
        db.rawQuery(
            "SELECT id, employee_id, work_date, status, daily_rate_cents, transport_daily_cents, " +
                "created_at, updated_at FROM daily_work_day ORDER BY id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val values = ContentValues()
                values.put("id", c.getString(0))
                values.put("employee_id", employeeMap[c.getLong(1)] ?: firstEmployeeId)
                values.put("work_date", c.getString(2))
                values.put("status", c.getString(3))
                values.put("daily_rate_cents", c.getLong(4))
                values.put("transport_daily_cents", c.getLong(5))
                values.put("created_at", c.getString(6))
                values.put("updated_at", c.getString(7))
                db.insertOrThrow("daily_work_day_v5", null, values)
            }
        }

        db.execSQL(
            "CREATE TABLE daily_payment_v5 (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "employee_id TEXT NOT NULL REFERENCES employee(id) ON DELETE CASCADE," +
                "actual_cents INTEGER NOT NULL CHECK(actual_cents >= 0)," +
                "received_date TEXT NOT NULL," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                "revision INTEGER NOT NULL DEFAULT 0" +
                ")"
        )
        db.rawQuery(
            "SELECT id, employee_id, actual_cents, received_date, created_at, updated_at " +
                "FROM daily_payment ORDER BY id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val values = ContentValues()
                values.put("id", c.getString(0))
                values.put("employee_id", employeeMap[c.getLong(1)] ?: firstEmployeeId)
                values.put("actual_cents", c.getLong(2))
                values.put("received_date", c.getString(3))
                values.put("created_at", c.getString(4))
                values.put("updated_at", c.getString(5))
                db.insertOrThrow("daily_payment_v5", null, values)
            }
        }

        db.execSQL(
            "CREATE TABLE daily_payment_day_v5 (" +
                "payment_id TEXT NOT NULL REFERENCES daily_payment(id) ON DELETE CASCADE," +
                "work_day_id TEXT NOT NULL UNIQUE REFERENCES daily_work_day(id) ON DELETE RESTRICT," +
                "PRIMARY KEY(payment_id, work_day_id)" +
                ")"
        )
        db.execSQL(
            "INSERT INTO daily_payment_day_v5 (payment_id, work_day_id) " +
                "SELECT payment_id, work_day_id FROM daily_payment_day"
        )

        db.execSQL("DROP TABLE daily_payment_day")
        db.execSQL("DROP TABLE daily_payment")
        db.execSQL("DROP TABLE daily_work_day")
        db.execSQL("DROP TABLE installment_absence")
        db.execSQL("DROP TABLE reminder")
        db.execSQL("DROP TABLE receipt")
        db.execSQL("DROP TABLE installment")
        db.execSQL("DROP TABLE employee")

        db.execSQL("ALTER TABLE employee_v5 RENAME TO employee")
        db.execSQL("ALTER TABLE installment_v5 RENAME TO installment")
        db.execSQL("ALTER TABLE receipt_v5 RENAME TO receipt")
        db.execSQL("ALTER TABLE reminder_v5 RENAME TO reminder")
        db.execSQL("ALTER TABLE installment_absence_v5 RENAME TO installment_absence")
        db.execSQL("ALTER TABLE daily_work_day_v5 RENAME TO daily_work_day")
        db.execSQL("ALTER TABLE daily_payment_v5 RENAME TO daily_payment")
        db.execSQL("ALTER TABLE daily_payment_day_v5 RENAME TO daily_payment_day")
        db.execSQL("CREATE INDEX installment_due_idx ON installment(status, due_date)")
        db.execSQL(
            "CREATE TABLE sync_tombstone (" +
                "entity_type TEXT NOT NULL," +
                "entity_id TEXT NOT NULL," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "PRIMARY KEY(entity_type, entity_id)" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE pending_op (" +
                "seq INTEGER PRIMARY KEY AUTOINCREMENT," +
                "op_id TEXT NOT NULL UNIQUE," +
                "entity_type TEXT NOT NULL," +
                "entity_id TEXT NOT NULL," +
                "operation TEXT NOT NULL CHECK(operation IN ('upsert', 'delete'))," +
                "field_keys TEXT NOT NULL," +
                "payload TEXT NOT NULL," +
                "base_revision INTEGER NOT NULL DEFAULT 0," +
                "status TEXT NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING', 'CONFLICT', 'REJECTED'))," +
                "conflict_json TEXT," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE sync_meta (" +
                "key TEXT PRIMARY KEY NOT NULL," +
                "value TEXT NOT NULL" +
                ")"
        )

        val prefs = appContext.getSharedPreferences(STATE_PREFERENCES, Context.MODE_PRIVATE)
        if (prefs.contains(LEGACY_SELECTED_EMPLOYEE_KEY)) {
            val oldSelected = prefs.getInt(LEGACY_SELECTED_EMPLOYEE_KEY, -1)
            val mapped = employeeMap[oldSelected.toLong()]
            val editor = prefs.edit().remove(LEGACY_SELECTED_EMPLOYEE_KEY)
            if (mapped != null) editor.putString(KEY_SELECTED_EMPLOYEE, mapped)
            editor.apply()
        }
    }

    companion object {
        const val DATABASE_NAME = "salary-controller.db"
        const val DATABASE_VERSION = 5
        const val STATE_PREFERENCES = "app_state"
        const val LEGACY_SELECTED_EMPLOYEE_KEY = "selected_employee_id"
        const val KEY_SELECTED_EMPLOYEE = "selected_employee_id_uuid"

        fun installmentId(employeeId: String, year: Int, month: Int, sequence: Int): String =
            String.format(java.util.Locale.ROOT, "profile-%s-%04d-%02d-%d", employeeId, year, month, sequence)
    }
}
