package com.miqu.android.doctor.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class OpdDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        private const val DATABASE_NAME = "doctor_opd.db"
        private const val DATABASE_VERSION = 1

        const val TABLE_PATIENTS = "opd_patients"
        const val COL_P_ID = "id"
        const val COL_P_REG_NO = "reg_no"
        const val COL_P_NAME = "name"
        const val COL_P_AGE = "age"
        const val COL_P_GENDER = "gender"
        const val COL_P_PHONE = "phone"
        const val COL_P_ADDRESS = "address"
        const val COL_P_CHIEF_COMPLAINTS = "chief_complaints"
        const val COL_P_HPI = "hpi"
        const val COL_P_PAST_HISTORY = "past_history"
        const val COL_P_DRUG_HISTORY = "drug_history"
        const val COL_P_ALLERGIC_HISTORY = "allergic_history"
        const val COL_P_MEDICINE_HISTORY = "medicine_history"
        const val COL_P_CREATED_AT = "created_at"
        const val COL_P_UPDATED_AT = "updated_at"

        const val TABLE_CHECKUPS = "opd_checkups"
        const val COL_C_ID = "id"
        const val COL_C_PATIENT_ID = "patient_id"
        const val COL_C_NUMBER = "checkup_number"
        const val COL_C_DATE = "checkup_date"
        const val COL_C_BP = "bp"
        const val COL_C_PR = "pr"
        const val COL_C_SPO2 = "spo2"
        const val COL_C_RR = "rr"
        const val COL_C_WEIGHT = "weight"
        const val COL_C_TEMP = "temp"
        const val COL_C_BUILD = "build"
        const val COL_C_APPEARANCE = "appearance"
        const val COL_C_PALLOR = "pallor"
        const val COL_C_ICTERUS = "icterus"
        const val COL_C_CYANOSIS = "cyanosis"
        const val COL_C_CLUBBING_DEFORMITY = "clubbing_deformity"
        const val COL_C_OEDEMA = "oedema"
        const val COL_C_PICDO_NOTES = "picdo_notes"
        const val COL_C_CNS = "cns"
        const val COL_C_CVS = "cvs"
        const val COL_C_CHEST = "chest"
        const val COL_C_PER_ABDOMEN = "per_abdomen"
        const val COL_C_LOCAL_EXAM = "local_examination"
        const val COL_C_DIAGNOSIS = "diagnosis"
        const val COL_C_SPECIAL_REMARKS = "special_remarks"
        const val COL_C_DRUGS_GIVEN = "drugs_given"
        const val COL_C_CREATED_AT = "created_at"
        const val COL_C_UPDATED_AT = "updated_at"

        @Volatile
        private var instance: OpdDatabaseHelper? = null

        fun getInstance(context: Context): OpdDatabaseHelper {
            return instance ?: synchronized(this) {
                instance ?: OpdDatabaseHelper(context).also { instance = it }
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_PATIENTS (
                $COL_P_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_P_REG_NO TEXT NOT NULL DEFAULT '',
                $COL_P_NAME TEXT NOT NULL,
                $COL_P_AGE TEXT NOT NULL DEFAULT '',
                $COL_P_GENDER TEXT NOT NULL DEFAULT '',
                $COL_P_PHONE TEXT NOT NULL DEFAULT '',
                $COL_P_ADDRESS TEXT NOT NULL DEFAULT '',
                $COL_P_CHIEF_COMPLAINTS TEXT NOT NULL DEFAULT '',
                $COL_P_HPI TEXT NOT NULL DEFAULT '',
                $COL_P_PAST_HISTORY TEXT NOT NULL DEFAULT '',
                $COL_P_DRUG_HISTORY TEXT NOT NULL DEFAULT '',
                $COL_P_ALLERGIC_HISTORY TEXT NOT NULL DEFAULT '',
                $COL_P_MEDICINE_HISTORY TEXT NOT NULL DEFAULT '',
                $COL_P_CREATED_AT INTEGER NOT NULL,
                $COL_P_UPDATED_AT INTEGER NOT NULL
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_CHECKUPS (
                $COL_C_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_C_PATIENT_ID INTEGER NOT NULL,
                $COL_C_NUMBER INTEGER NOT NULL,
                $COL_C_DATE INTEGER NOT NULL,
                $COL_C_BP TEXT NOT NULL DEFAULT '',
                $COL_C_PR TEXT NOT NULL DEFAULT '',
                $COL_C_SPO2 TEXT NOT NULL DEFAULT '',
                $COL_C_RR TEXT NOT NULL DEFAULT '',
                $COL_C_WEIGHT TEXT NOT NULL DEFAULT '',
                $COL_C_TEMP TEXT NOT NULL DEFAULT '',
                $COL_C_BUILD TEXT NOT NULL DEFAULT '',
                $COL_C_APPEARANCE TEXT NOT NULL DEFAULT '',
                $COL_C_PALLOR INTEGER NOT NULL DEFAULT 0,
                $COL_C_ICTERUS INTEGER NOT NULL DEFAULT 0,
                $COL_C_CYANOSIS INTEGER NOT NULL DEFAULT 0,
                $COL_C_CLUBBING_DEFORMITY INTEGER NOT NULL DEFAULT 0,
                $COL_C_OEDEMA INTEGER NOT NULL DEFAULT 0,
                $COL_C_PICDO_NOTES TEXT NOT NULL DEFAULT '',
                $COL_C_CNS TEXT NOT NULL DEFAULT '',
                $COL_C_CVS TEXT NOT NULL DEFAULT '',
                $COL_C_CHEST TEXT NOT NULL DEFAULT '',
                $COL_C_PER_ABDOMEN TEXT NOT NULL DEFAULT '',
                $COL_C_LOCAL_EXAM TEXT NOT NULL DEFAULT '',
                $COL_C_DIAGNOSIS TEXT NOT NULL DEFAULT '',
                $COL_C_SPECIAL_REMARKS TEXT NOT NULL DEFAULT '',
                $COL_C_DRUGS_GIVEN TEXT NOT NULL DEFAULT '',
                $COL_C_CREATED_AT INTEGER NOT NULL,
                $COL_C_UPDATED_AT INTEGER NOT NULL,
                FOREIGN KEY ($COL_C_PATIENT_ID) REFERENCES $TABLE_PATIENTS ($COL_P_ID) ON DELETE CASCADE
            );
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX idx_opd_patients_name ON $TABLE_PATIENTS ($COL_P_NAME);")
        db.execSQL("CREATE INDEX idx_opd_patients_updated ON $TABLE_PATIENTS ($COL_P_UPDATED_AT);")
        db.execSQL("CREATE INDEX idx_opd_checkups_patient ON $TABLE_CHECKUPS ($COL_C_PATIENT_ID, $COL_C_NUMBER);")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial version 1
    }

    fun insertPatient(patient: OpdPatientEntity): Long {
        val now = System.currentTimeMillis()
        val cv = patient.toContentValues(createdAt = now, updatedAt = now)
        return writableDatabase.insert(TABLE_PATIENTS, null, cv)
    }

    fun updatePatient(patient: OpdPatientEntity): Int {
        val now = System.currentTimeMillis()
        val cv = patient.toContentValues(createdAt = patient.createdAt, updatedAt = now)
        return writableDatabase.update(
            TABLE_PATIENTS,
            cv,
            "$COL_P_ID = ?",
            arrayOf(patient.id.toString())
        )
    }

    fun deletePatient(patientId: Long): Int {
        return writableDatabase.delete(
            TABLE_PATIENTS,
            "$COL_P_ID = ?",
            arrayOf(patientId.toString())
        )
    }

    fun getPatientById(patientId: Long): OpdPatientEntity? {
        readableDatabase.query(
            TABLE_PATIENTS,
            null,
            "$COL_P_ID = ?",
            arrayOf(patientId.toString()),
            null,
            null,
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.toPatientEntity()
            }
        }
        return null
    }

    fun getAllPatientSummaries(): List<OpdPatientSummary> {
        return queryPatientSummaries(null)
    }

    fun searchPatientSummaries(query: String): List<OpdPatientSummary> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return getAllPatientSummaries()
        return queryPatientSummaries(trimmed)
    }

    private fun queryPatientSummaries(searchQuery: String?): List<OpdPatientSummary> {
        val baseSql = """
            SELECT p.*,
                (SELECT COUNT(*) FROM $TABLE_CHECKUPS c WHERE c.$COL_C_PATIENT_ID = p.$COL_P_ID) AS checkup_count,
                COALESCE((SELECT c.$COL_C_DIAGNOSIS FROM $TABLE_CHECKUPS c WHERE c.$COL_C_PATIENT_ID = p.$COL_P_ID ORDER BY c.$COL_C_NUMBER DESC LIMIT 1), '') AS last_diagnosis,
                (SELECT c.$COL_C_DATE FROM $TABLE_CHECKUPS c WHERE c.$COL_C_PATIENT_ID = p.$COL_P_ID ORDER BY c.$COL_C_NUMBER DESC LIMIT 1) AS last_checkup_at
            FROM $TABLE_PATIENTS p
        """.trimIndent()

        val sql: String
        val args: Array<String>?
        if (searchQuery != null) {
            val like = "%$searchQuery%"
            sql = """
                $baseSql
                WHERE p.$COL_P_NAME LIKE ?
                   OR p.$COL_P_REG_NO LIKE ?
                   OR p.$COL_P_PHONE LIKE ?
                   OR p.$COL_P_CHIEF_COMPLAINTS LIKE ?
                   OR EXISTS (
                       SELECT 1 FROM $TABLE_CHECKUPS c
                       WHERE c.$COL_C_PATIENT_ID = p.$COL_P_ID
                         AND (c.$COL_C_DIAGNOSIS LIKE ? OR c.$COL_C_DRUGS_GIVEN LIKE ?)
                   )
                ORDER BY p.$COL_P_UPDATED_AT DESC
            """.trimIndent()
            args = arrayOf(like, like, like, like, like, like)
        } else {
            sql = "$baseSql ORDER BY p.$COL_P_UPDATED_AT DESC"
            args = null
        }

        val list = mutableListOf<OpdPatientSummary>()
        readableDatabase.rawQuery(sql, args).use { cursor ->
            val countIdx = cursor.getColumnIndexOrThrow("checkup_count")
            val diagIdx = cursor.getColumnIndexOrThrow("last_diagnosis")
            val lastDateIdx = cursor.getColumnIndexOrThrow("last_checkup_at")
            while (cursor.moveToNext()) {
                val patient = cursor.toPatientEntity()
                val count = cursor.getInt(countIdx)
                val lastDiag = cursor.getString(diagIdx) ?: ""
                val lastDate = if (cursor.isNull(lastDateIdx)) null else cursor.getLong(lastDateIdx)
                list.add(OpdPatientSummary(patient, count, lastDiag, lastDate))
            }
        }
        return list
    }

    fun getNextCheckupNumber(patientId: Long): Int {
        readableDatabase.rawQuery(
            "SELECT COALESCE(MAX($COL_C_NUMBER), 0) + 1 FROM $TABLE_CHECKUPS WHERE $COL_C_PATIENT_ID = ?",
            arrayOf(patientId.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getInt(0)
            }
        }
        return 1
    }

    fun getCheckupsForPatient(patientId: Long): List<OpdCheckupEntity> {
        val list = mutableListOf<OpdCheckupEntity>()
        readableDatabase.query(
            TABLE_CHECKUPS,
            null,
            "$COL_C_PATIENT_ID = ?",
            arrayOf(patientId.toString()),
            null,
            null,
            "$COL_C_NUMBER DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(cursor.toCheckupEntity())
            }
        }
        return list
    }

    fun getCheckupById(checkupId: Long): OpdCheckupEntity? {
        readableDatabase.query(
            TABLE_CHECKUPS,
            null,
            "$COL_C_ID = ?",
            arrayOf(checkupId.toString()),
            null,
            null,
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.toCheckupEntity()
            }
        }
        return null
    }

    fun insertCheckup(checkup: OpdCheckupEntity): Long {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        val nextNum = if (checkup.checkupNumber > 0) checkup.checkupNumber else getNextCheckupNumber(checkup.patientId)
        val cv = checkup.copy(checkupNumber = nextNum).toContentValues(createdAt = now, updatedAt = now)
        val id = db.insert(TABLE_CHECKUPS, null, cv)
        if (id > 0) {
            touchPatientUpdatedAt(db, checkup.patientId, now)
        }
        return id
    }

    fun updateCheckup(checkup: OpdCheckupEntity): Int {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        val cv = checkup.toContentValues(createdAt = checkup.createdAt, updatedAt = now)
        val rows = db.update(
            TABLE_CHECKUPS,
            cv,
            "$COL_C_ID = ?",
            arrayOf(checkup.id.toString())
        )
        if (rows > 0) {
            touchPatientUpdatedAt(db, checkup.patientId, now)
        }
        return rows
    }

    fun deleteCheckup(checkupId: Long, patientId: Long): Int {
        val db = writableDatabase
        val rows = db.delete(
            TABLE_CHECKUPS,
            "$COL_C_ID = ?",
            arrayOf(checkupId.toString())
        )
        if (rows > 0) {
            touchPatientUpdatedAt(db, patientId, System.currentTimeMillis())
        }
        return rows
    }

    private fun touchPatientUpdatedAt(db: SQLiteDatabase, patientId: Long, timestamp: Long) {
        val cv = ContentValues().apply { put(COL_P_UPDATED_AT, timestamp) }
        db.update(TABLE_PATIENTS, cv, "$COL_P_ID = ?", arrayOf(patientId.toString()))
    }

    private fun OpdPatientEntity.toContentValues(createdAt: Long, updatedAt: Long): ContentValues {
        return ContentValues().apply {
            put(COL_P_REG_NO, regNo)
            put(COL_P_NAME, name)
            put(COL_P_AGE, age)
            put(COL_P_GENDER, gender)
            put(COL_P_PHONE, phone)
            put(COL_P_ADDRESS, address)
            put(COL_P_CHIEF_COMPLAINTS, chiefComplaints)
            put(COL_P_HPI, hpi)
            put(COL_P_PAST_HISTORY, pastHistory)
            put(COL_P_DRUG_HISTORY, drugHistory)
            put(COL_P_ALLERGIC_HISTORY, allergicHistory)
            put(COL_P_MEDICINE_HISTORY, medicineHistory)
            put(COL_P_CREATED_AT, createdAt)
            put(COL_P_UPDATED_AT, updatedAt)
        }
    }

    private fun OpdCheckupEntity.toContentValues(createdAt: Long, updatedAt: Long): ContentValues {
        return ContentValues().apply {
            put(COL_C_PATIENT_ID, patientId)
            put(COL_C_NUMBER, checkupNumber)
            put(COL_C_DATE, checkupDate)
            put(COL_C_BP, bp)
            put(COL_C_PR, pr)
            put(COL_C_SPO2, spo2)
            put(COL_C_RR, rr)
            put(COL_C_WEIGHT, weight)
            put(COL_C_TEMP, temp)
            put(COL_C_BUILD, build)
            put(COL_C_APPEARANCE, appearance)
            put(COL_C_PALLOR, if (pallor) 1 else 0)
            put(COL_C_ICTERUS, if (icterus) 1 else 0)
            put(COL_C_CYANOSIS, if (cyanosis) 1 else 0)
            put(COL_C_CLUBBING_DEFORMITY, if (clubbingDeformity) 1 else 0)
            put(COL_C_OEDEMA, if (oedema) 1 else 0)
            put(COL_C_PICDO_NOTES, picdoNotes)
            put(COL_C_CNS, cns)
            put(COL_C_CVS, cvs)
            put(COL_C_CHEST, chest)
            put(COL_C_PER_ABDOMEN, perAbdomen)
            put(COL_C_LOCAL_EXAM, localExamination)
            put(COL_C_DIAGNOSIS, diagnosis)
            put(COL_C_SPECIAL_REMARKS, specialRemarks)
            put(COL_C_DRUGS_GIVEN, drugsGiven)
            put(COL_C_CREATED_AT, createdAt)
            put(COL_C_UPDATED_AT, updatedAt)
        }
    }

    private fun Cursor.toPatientEntity(): OpdPatientEntity {
        return OpdPatientEntity(
            id = getLong(getColumnIndexOrThrow(COL_P_ID)),
            regNo = getString(getColumnIndexOrThrow(COL_P_REG_NO)) ?: "",
            name = getString(getColumnIndexOrThrow(COL_P_NAME)) ?: "",
            age = getString(getColumnIndexOrThrow(COL_P_AGE)) ?: "",
            gender = getString(getColumnIndexOrThrow(COL_P_GENDER)) ?: "",
            phone = getString(getColumnIndexOrThrow(COL_P_PHONE)) ?: "",
            address = getString(getColumnIndexOrThrow(COL_P_ADDRESS)) ?: "",
            chiefComplaints = getString(getColumnIndexOrThrow(COL_P_CHIEF_COMPLAINTS)) ?: "",
            hpi = getString(getColumnIndexOrThrow(COL_P_HPI)) ?: "",
            pastHistory = getString(getColumnIndexOrThrow(COL_P_PAST_HISTORY)) ?: "",
            drugHistory = getString(getColumnIndexOrThrow(COL_P_DRUG_HISTORY)) ?: "",
            allergicHistory = getString(getColumnIndexOrThrow(COL_P_ALLERGIC_HISTORY)) ?: "",
            medicineHistory = getString(getColumnIndexOrThrow(COL_P_MEDICINE_HISTORY)) ?: "",
            createdAt = getLong(getColumnIndexOrThrow(COL_P_CREATED_AT)),
            updatedAt = getLong(getColumnIndexOrThrow(COL_P_UPDATED_AT))
        )
    }

    private fun Cursor.toCheckupEntity(): OpdCheckupEntity {
        return OpdCheckupEntity(
            id = getLong(getColumnIndexOrThrow(COL_C_ID)),
            patientId = getLong(getColumnIndexOrThrow(COL_C_PATIENT_ID)),
            checkupNumber = getInt(getColumnIndexOrThrow(COL_C_NUMBER)),
            checkupDate = getLong(getColumnIndexOrThrow(COL_C_DATE)),
            bp = getString(getColumnIndexOrThrow(COL_C_BP)) ?: "",
            pr = getString(getColumnIndexOrThrow(COL_C_PR)) ?: "",
            spo2 = getString(getColumnIndexOrThrow(COL_C_SPO2)) ?: "",
            rr = getString(getColumnIndexOrThrow(COL_C_RR)) ?: "",
            weight = getString(getColumnIndexOrThrow(COL_C_WEIGHT)) ?: "",
            temp = getString(getColumnIndexOrThrow(COL_C_TEMP)) ?: "",
            build = getString(getColumnIndexOrThrow(COL_C_BUILD)) ?: "",
            appearance = getString(getColumnIndexOrThrow(COL_C_APPEARANCE)) ?: "",
            pallor = getInt(getColumnIndexOrThrow(COL_C_PALLOR)) == 1,
            icterus = getInt(getColumnIndexOrThrow(COL_C_ICTERUS)) == 1,
            cyanosis = getInt(getColumnIndexOrThrow(COL_C_CYANOSIS)) == 1,
            clubbingDeformity = getInt(getColumnIndexOrThrow(COL_C_CLUBBING_DEFORMITY)) == 1,
            oedema = getInt(getColumnIndexOrThrow(COL_C_OEDEMA)) == 1,
            picdoNotes = getString(getColumnIndexOrThrow(COL_C_PICDO_NOTES)) ?: "",
            cns = getString(getColumnIndexOrThrow(COL_C_CNS)) ?: "",
            cvs = getString(getColumnIndexOrThrow(COL_C_CVS)) ?: "",
            chest = getString(getColumnIndexOrThrow(COL_C_CHEST)) ?: "",
            perAbdomen = getString(getColumnIndexOrThrow(COL_C_PER_ABDOMEN)) ?: "",
            localExamination = getString(getColumnIndexOrThrow(COL_C_LOCAL_EXAM)) ?: "",
            diagnosis = getString(getColumnIndexOrThrow(COL_C_DIAGNOSIS)) ?: "",
            specialRemarks = getString(getColumnIndexOrThrow(COL_C_SPECIAL_REMARKS)) ?: "",
            drugsGiven = getString(getColumnIndexOrThrow(COL_C_DRUGS_GIVEN)) ?: "",
            createdAt = getLong(getColumnIndexOrThrow(COL_C_CREATED_AT)),
            updatedAt = getLong(getColumnIndexOrThrow(COL_C_UPDATED_AT))
        )
    }
}
