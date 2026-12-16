package br.com.salarycontroller.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class SalaryDbHelper(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE salary_profile (" +
                "id INTEGER PRIMARY KEY CHECK(id = 1)," +
                "person_name TEXT NOT NULL DEFAULT ''," +
                "first_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(first_expected_cents >= 0)," +
                "second_expected_cents INTEGER NOT NULL DEFAULT 0 CHECK(second_expected_cents >= 0)," +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0 CHECK(transport_daily_cents >= 0)," +
                "reminder_hour INTEGER NOT NULL DEFAULT 9 CHECK(reminder_hour BETWEEN 0 AND 23)," +
                "reminder_minute INTEGER NOT NULL DEFAULT 0 CHECK(reminder_minute BETWEEN 0 AND 59)," +
                "calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027'," +
                "calendar_version INTEGER NOT NULL DEFAULT 1" +
                ")"
        )
        db.execSQL("INSERT INTO salary_profile (id) VALUES (1)")
        db.execSQL(
            "CREATE TABLE installment (" +
                "id TEXT PRIMARY KEY NOT NULL," +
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
                "UNIQUE(year, month, sequence)" +
                ")"
        )
        db.execSQL("CREATE INDEX installment_due_idx ON installment(status, due_date)")
        db.execSQL(
            "CREATE TABLE receipt (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE," +
                "display_name TEXT NOT NULL," +
                "mime_type TEXT NOT NULL," +
                "relative_path TEXT NOT NULL UNIQUE," +
                "size_bytes INTEGER NOT NULL CHECK(size_bytes >= 0)," +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                ")"
        )
        db.execSQL(
            "CREATE TABLE reminder (" +
                "id TEXT PRIMARY KEY NOT NULL," +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE," +
                "kind TEXT NOT NULL CHECK(kind IN ('DAY_BEFORE', 'DUE_DATE'))," +
                "trigger_at TEXT NOT NULL," +
                "enabled INTEGER NOT NULL DEFAULT 1 CHECK(enabled IN (0, 1))," +
                "UNIQUE(installment_id, kind)" +
                ")"
        )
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
    }

    companion object {
        const val DATABASE_NAME = "salary-controller.db"
        private const val DATABASE_VERSION = 2
    }
}
