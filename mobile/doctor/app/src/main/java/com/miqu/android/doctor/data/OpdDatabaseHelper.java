package com.miqu.android.doctor.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

public class OpdDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "doctor_opd.db";
    private static final int DATABASE_VERSION = 2;

    public static final String TABLE_PATIENTS = "opd_patients";
    public static final String COL_P_ID = "id";
    public static final String COL_P_REG_NO = "reg_no";
    public static final String COL_P_NAME = "name";
    public static final String COL_P_AGE = "age";
    public static final String COL_P_GENDER = "gender";
    public static final String COL_P_PHONE = "phone";
    public static final String COL_P_ADDRESS = "address";
    public static final String COL_P_SIGNIFICANT_DISEASE = "significant_disease";
    public static final String COL_P_CHIEF_COMPLAINTS = "chief_complaints";
    public static final String COL_P_HPI = "hpi";
    public static final String COL_P_PAST_HISTORY = "past_history";
    public static final String COL_P_DRUG_HISTORY = "drug_history";
    public static final String COL_P_ALLERGIC_HISTORY = "allergic_history";
    public static final String COL_P_MEDICINE_HISTORY = "medicine_history";
    public static final String COL_P_CREATED_AT = "created_at";
    public static final String COL_P_UPDATED_AT = "updated_at";

    public static final String TABLE_CHECKUPS = "opd_checkups";
    public static final String COL_C_ID = "id";
    public static final String COL_C_PATIENT_ID = "patient_id";
    public static final String COL_C_NUMBER = "checkup_number";
    public static final String COL_C_DATE = "checkup_date";
    public static final String COL_C_BP = "bp";
    public static final String COL_C_RBS = "rbs";
    public static final String COL_C_PR = "pr";
    public static final String COL_C_SPO2 = "spo2";
    public static final String COL_C_RR = "rr";
    public static final String COL_C_WEIGHT = "weight";
    public static final String COL_C_TEMP = "temp";
    public static final String COL_C_BUILD = "build";
    public static final String COL_C_APPEARANCE = "appearance";
    public static final String COL_C_PALLOR = "pallor";
    public static final String COL_C_ICTERUS = "icterus";
    public static final String COL_C_CYANOSIS = "cyanosis";
    public static final String COL_C_CLUBBING_DEFORMITY = "clubbing_deformity";
    public static final String COL_C_OEDEMA = "oedema";
    public static final String COL_C_PICDO_NOTES = "picdo_notes";
    public static final String COL_C_CNS = "cns";
    public static final String COL_C_CVS = "cvs";
    public static final String COL_C_CHEST = "chest";
    public static final String COL_C_PER_ABDOMEN = "per_abdomen";
    public static final String COL_C_LOCAL_EXAM = "local_examination";
    public static final String COL_C_DIAGNOSIS = "diagnosis";
    public static final String COL_C_SPECIAL_REMARKS = "special_remarks";
    public static final String COL_C_DRUGS_GIVEN = "drugs_given";
    public static final String COL_C_BLOOD_REPORT = "blood_report";
    public static final String COL_C_CREATED_AT = "created_at";
    public static final String COL_C_UPDATED_AT = "updated_at";

    private static volatile OpdDatabaseHelper instance;

    private OpdDatabaseHelper(Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
    }

    public static OpdDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            synchronized (OpdDatabaseHelper.class) {
                if (instance == null) {
                    instance = new OpdDatabaseHelper(context);
                }
            }
        }
        return instance;
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_PATIENTS + " ("
                + COL_P_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                + COL_P_REG_NO + " TEXT NOT NULL DEFAULT '',"
                + COL_P_NAME + " TEXT NOT NULL,"
                + COL_P_AGE + " TEXT NOT NULL DEFAULT '',"
                + COL_P_GENDER + " TEXT NOT NULL DEFAULT '',"
                + COL_P_PHONE + " TEXT NOT NULL DEFAULT '',"
                + COL_P_ADDRESS + " TEXT NOT NULL DEFAULT '',"
                + COL_P_SIGNIFICANT_DISEASE + " TEXT NOT NULL DEFAULT '',"
                + COL_P_CHIEF_COMPLAINTS + " TEXT NOT NULL DEFAULT '',"
                + COL_P_HPI + " TEXT NOT NULL DEFAULT '',"
                + COL_P_PAST_HISTORY + " TEXT NOT NULL DEFAULT '',"
                + COL_P_DRUG_HISTORY + " TEXT NOT NULL DEFAULT '',"
                + COL_P_ALLERGIC_HISTORY + " TEXT NOT NULL DEFAULT '',"
                + COL_P_MEDICINE_HISTORY + " TEXT NOT NULL DEFAULT '',"
                + COL_P_CREATED_AT + " INTEGER NOT NULL,"
                + COL_P_UPDATED_AT + " INTEGER NOT NULL"
                + ");");

        db.execSQL("CREATE TABLE " + TABLE_CHECKUPS + " ("
                + COL_C_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                + COL_C_PATIENT_ID + " INTEGER NOT NULL,"
                + COL_C_NUMBER + " INTEGER NOT NULL,"
                + COL_C_DATE + " INTEGER NOT NULL,"
                + COL_C_BP + " TEXT NOT NULL DEFAULT '',"
                + COL_C_RBS + " TEXT NOT NULL DEFAULT '',"
                + COL_C_PR + " TEXT NOT NULL DEFAULT '',"
                + COL_C_SPO2 + " TEXT NOT NULL DEFAULT '',"
                + COL_C_RR + " TEXT NOT NULL DEFAULT '',"
                + COL_C_WEIGHT + " TEXT NOT NULL DEFAULT '',"
                + COL_C_TEMP + " TEXT NOT NULL DEFAULT '',"
                + COL_C_BUILD + " TEXT NOT NULL DEFAULT '',"
                + COL_C_APPEARANCE + " TEXT NOT NULL DEFAULT '',"
                + COL_C_PALLOR + " INTEGER NOT NULL DEFAULT 0,"
                + COL_C_ICTERUS + " INTEGER NOT NULL DEFAULT 0,"
                + COL_C_CYANOSIS + " INTEGER NOT NULL DEFAULT 0,"
                + COL_C_CLUBBING_DEFORMITY + " INTEGER NOT NULL DEFAULT 0,"
                + COL_C_OEDEMA + " INTEGER NOT NULL DEFAULT 0,"
                + COL_C_PICDO_NOTES + " TEXT NOT NULL DEFAULT '',"
                + COL_C_CNS + " TEXT NOT NULL DEFAULT '',"
                + COL_C_CVS + " TEXT NOT NULL DEFAULT '',"
                + COL_C_CHEST + " TEXT NOT NULL DEFAULT '',"
                + COL_C_PER_ABDOMEN + " TEXT NOT NULL DEFAULT '',"
                + COL_C_LOCAL_EXAM + " TEXT NOT NULL DEFAULT '',"
                + COL_C_DIAGNOSIS + " TEXT NOT NULL DEFAULT '',"
                + COL_C_SPECIAL_REMARKS + " TEXT NOT NULL DEFAULT '',"
                + COL_C_DRUGS_GIVEN + " TEXT NOT NULL DEFAULT '',"
                + COL_C_BLOOD_REPORT + " TEXT NOT NULL DEFAULT '',"
                + COL_C_CREATED_AT + " INTEGER NOT NULL,"
                + COL_C_UPDATED_AT + " INTEGER NOT NULL,"
                + "FOREIGN KEY (" + COL_C_PATIENT_ID + ") REFERENCES " + TABLE_PATIENTS + " (" + COL_P_ID + ") ON DELETE CASCADE"
                + ");");

        db.execSQL("CREATE INDEX idx_opd_patients_name ON " + TABLE_PATIENTS + " (" + COL_P_NAME + ");");
        db.execSQL("CREATE INDEX idx_opd_patients_updated ON " + TABLE_PATIENTS + " (" + COL_P_UPDATED_AT + ");");
        db.execSQL("CREATE INDEX idx_opd_checkups_patient ON " + TABLE_CHECKUPS + " (" + COL_C_PATIENT_ID + ", " + COL_C_NUMBER + ");");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE " + TABLE_PATIENTS
                    + " ADD COLUMN " + COL_P_SIGNIFICANT_DISEASE + " TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE " + TABLE_CHECKUPS
                    + " ADD COLUMN " + COL_C_RBS + " TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE " + TABLE_CHECKUPS
                    + " ADD COLUMN " + COL_C_BLOOD_REPORT + " TEXT NOT NULL DEFAULT ''");
        }
    }

    public long insertPatient(OpdPatientEntity patient) {
        long now = System.currentTimeMillis();
        ContentValues cv = toContentValues(patient, now, now);
        return getWritableDatabase().insert(TABLE_PATIENTS, null, cv);
    }

    public int updatePatient(OpdPatientEntity patient) {
        long now = System.currentTimeMillis();
        ContentValues cv = toContentValues(patient, patient.createdAt, now);
        return getWritableDatabase().update(
                TABLE_PATIENTS, cv, COL_P_ID + " = ?", new String[]{String.valueOf(patient.id)});
    }

    public int deletePatient(long patientId) {
        return getWritableDatabase().delete(
                TABLE_PATIENTS, COL_P_ID + " = ?", new String[]{String.valueOf(patientId)});
    }

    public OpdPatientEntity getPatientById(long patientId) {
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_PATIENTS, null, COL_P_ID + " = ?", new String[]{String.valueOf(patientId)},
                null, null, null)) {
            if (cursor.moveToFirst()) {
                return cursorToPatientEntity(cursor);
            }
        }
        return null;
    }

    public List<OpdPatientSummary> getAllPatientSummaries() {
        return queryPatientSummaries(null);
    }

    public List<OpdPatientSummary> searchPatientSummaries(String query) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) return getAllPatientSummaries();
        return queryPatientSummaries(trimmed);
    }

    private List<OpdPatientSummary> queryPatientSummaries(String searchQuery) {
        String baseSql = "SELECT p.*, "
                + "(SELECT COUNT(*) FROM " + TABLE_CHECKUPS + " c WHERE c." + COL_C_PATIENT_ID + " = p." + COL_P_ID + ") AS checkup_count, "
                + "COALESCE((SELECT c." + COL_C_DIAGNOSIS + " FROM " + TABLE_CHECKUPS + " c WHERE c." + COL_C_PATIENT_ID + " = p." + COL_P_ID + " ORDER BY c." + COL_C_NUMBER + " DESC LIMIT 1), '') AS last_diagnosis, "
                + "(SELECT c." + COL_C_DATE + " FROM " + TABLE_CHECKUPS + " c WHERE c." + COL_C_PATIENT_ID + " = p." + COL_P_ID + " ORDER BY c." + COL_C_NUMBER + " DESC LIMIT 1) AS last_checkup_at "
                + "FROM " + TABLE_PATIENTS + " p";

        String sql;
        String[] args;
        if (searchQuery != null) {
            String[] tokens = searchQuery.split("\\s+");
            StringBuilder whereClause = new StringBuilder(" WHERE ");
            List<String> argList = new ArrayList<>();
            String normalizedPhoneExpr = "REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(p." + COL_P_PHONE
                    + ", ' ', ''), '-', ''), '+', ''), '(', ''), ')', '')";

            for (int i = 0; i < tokens.length; i++) {
                String token = tokens[i];
                if (i > 0) {
                    whereClause.append(" AND ");
                }
                String like = "%" + token + "%";
                String digitsOnly = token.replaceAll("[\\s\\-+()]", "");
                boolean hasDigits = !digitsOnly.isEmpty();

                whereClause.append("(")
                        .append("p.").append(COL_P_NAME).append(" LIKE ? ")
                        .append("OR p.").append(COL_P_REG_NO).append(" LIKE ? ")
                        .append("OR p.").append(COL_P_PHONE).append(" LIKE ? ");
                argList.add(like);
                argList.add(like);
                argList.add(like);

                if (hasDigits) {
                    whereClause.append("OR ").append(normalizedPhoneExpr).append(" LIKE ? ");
                    argList.add("%" + digitsOnly + "%");
                }

                whereClause.append("OR p.").append(COL_P_ADDRESS).append(" LIKE ? ")
                        .append("OR p.").append(COL_P_SIGNIFICANT_DISEASE).append(" LIKE ? ")
                        .append("OR p.").append(COL_P_CHIEF_COMPLAINTS).append(" LIKE ? ")
                        .append("OR EXISTS (SELECT 1 FROM ").append(TABLE_CHECKUPS).append(" c WHERE c.")
                        .append(COL_C_PATIENT_ID).append(" = p.").append(COL_P_ID)
                        .append(" AND (c.").append(COL_C_DIAGNOSIS).append(" LIKE ? OR c.")
                        .append(COL_C_DRUGS_GIVEN).append(" LIKE ? OR c.")
                        .append(COL_C_BLOOD_REPORT).append(" LIKE ?))")
                        .append(")");

                argList.add(like);
                argList.add(like);
                argList.add(like);
                argList.add(like);
                argList.add(like);
                argList.add(like);
            }

            sql = baseSql + whereClause + " ORDER BY p." + COL_P_UPDATED_AT + " DESC";
            args = argList.toArray(new String[0]);
        } else {
            sql = baseSql + " ORDER BY p." + COL_P_UPDATED_AT + " DESC";
            args = null;
        }

        List<OpdPatientSummary> list = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            int countIdx = cursor.getColumnIndexOrThrow("checkup_count");
            int diagIdx = cursor.getColumnIndexOrThrow("last_diagnosis");
            int lastDateIdx = cursor.getColumnIndexOrThrow("last_checkup_at");
            while (cursor.moveToNext()) {
                OpdPatientEntity patient = cursorToPatientEntity(cursor);
                int count = cursor.getInt(countIdx);
                String lastDiag = cursor.getString(diagIdx);
                if (lastDiag == null) lastDiag = "";
                Long lastDate = cursor.isNull(lastDateIdx) ? null : cursor.getLong(lastDateIdx);
                list.add(new OpdPatientSummary(patient, count, lastDiag, lastDate));
            }
        }
        return list;
    }

    public int getNextCheckupNumber(long patientId) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(MAX(" + COL_C_NUMBER + "), 0) + 1 FROM " + TABLE_CHECKUPS + " WHERE " + COL_C_PATIENT_ID + " = ?",
                new String[]{String.valueOf(patientId)})) {
            if (cursor.moveToFirst()) {
                return cursor.getInt(0);
            }
        }
        return 1;
    }

    public List<OpdCheckupEntity> getCheckupsForPatient(long patientId) {
        List<OpdCheckupEntity> list = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_CHECKUPS, null, COL_C_PATIENT_ID + " = ?",
                new String[]{String.valueOf(patientId)}, null, null, COL_C_NUMBER + " DESC")) {
            while (cursor.moveToNext()) {
                list.add(cursorToCheckupEntity(cursor));
            }
        }
        return list;
    }

    public OpdCheckupEntity getCheckupById(long checkupId) {
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_CHECKUPS, null, COL_C_ID + " = ?",
                new String[]{String.valueOf(checkupId)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                return cursorToCheckupEntity(cursor);
            }
        }
        return null;
    }

    public long insertCheckup(OpdCheckupEntity checkup) {
        long now = System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        int nextNum = checkup.checkupNumber > 0 ? checkup.checkupNumber : getNextCheckupNumber(checkup.patientId);
        checkup.checkupNumber = nextNum;
        ContentValues cv = toContentValues(checkup, now, now);
        long id = db.insert(TABLE_CHECKUPS, null, cv);
        if (id > 0) {
            touchPatientUpdatedAt(db, checkup.patientId, now);
        }
        return id;
    }

    public int updateCheckup(OpdCheckupEntity checkup) {
        long now = System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = toContentValues(checkup, checkup.createdAt, now);
        int rows = db.update(TABLE_CHECKUPS, cv, COL_C_ID + " = ?", new String[]{String.valueOf(checkup.id)});
        if (rows > 0) {
            touchPatientUpdatedAt(db, checkup.patientId, now);
        }
        return rows;
    }

    public int deleteCheckup(long checkupId, long patientId) {
        SQLiteDatabase db = getWritableDatabase();
        int rows = db.delete(TABLE_CHECKUPS, COL_C_ID + " = ?", new String[]{String.valueOf(checkupId)});
        if (rows > 0) {
            touchPatientUpdatedAt(db, patientId, System.currentTimeMillis());
        }
        return rows;
    }

    private void touchPatientUpdatedAt(SQLiteDatabase db, long patientId, long timestamp) {
        ContentValues cv = new ContentValues();
        cv.put(COL_P_UPDATED_AT, timestamp);
        db.update(TABLE_PATIENTS, cv, COL_P_ID + " = ?", new String[]{String.valueOf(patientId)});
    }

    private ContentValues toContentValues(OpdPatientEntity p, long createdAt, long updatedAt) {
        ContentValues cv = new ContentValues();
        cv.put(COL_P_REG_NO, p.regNo);
        cv.put(COL_P_NAME, p.name);
        cv.put(COL_P_AGE, p.age);
        cv.put(COL_P_GENDER, p.gender);
        cv.put(COL_P_PHONE, p.phone);
        cv.put(COL_P_ADDRESS, p.address);
        cv.put(COL_P_SIGNIFICANT_DISEASE, p.significantDisease);
        cv.put(COL_P_CHIEF_COMPLAINTS, p.chiefComplaints);
        cv.put(COL_P_HPI, p.hpi);
        cv.put(COL_P_PAST_HISTORY, p.pastHistory);
        cv.put(COL_P_DRUG_HISTORY, p.drugHistory);
        cv.put(COL_P_ALLERGIC_HISTORY, p.allergicHistory);
        cv.put(COL_P_MEDICINE_HISTORY, p.medicineHistory);
        cv.put(COL_P_CREATED_AT, createdAt);
        cv.put(COL_P_UPDATED_AT, updatedAt);
        return cv;
    }

    private ContentValues toContentValues(OpdCheckupEntity c, long createdAt, long updatedAt) {
        ContentValues cv = new ContentValues();
        cv.put(COL_C_PATIENT_ID, c.patientId);
        cv.put(COL_C_NUMBER, c.checkupNumber);
        cv.put(COL_C_DATE, c.checkupDate);
        cv.put(COL_C_BP, c.bp);
        cv.put(COL_C_RBS, c.rbs);
        cv.put(COL_C_PR, c.pr);
        cv.put(COL_C_SPO2, c.spo2);
        cv.put(COL_C_RR, c.rr);
        cv.put(COL_C_WEIGHT, c.weight);
        cv.put(COL_C_TEMP, c.temp);
        cv.put(COL_C_BUILD, c.build);
        cv.put(COL_C_APPEARANCE, c.appearance);
        cv.put(COL_C_PALLOR, c.pallor ? 1 : 0);
        cv.put(COL_C_ICTERUS, c.icterus ? 1 : 0);
        cv.put(COL_C_CYANOSIS, c.cyanosis ? 1 : 0);
        cv.put(COL_C_CLUBBING_DEFORMITY, c.clubbingDeformity ? 1 : 0);
        cv.put(COL_C_OEDEMA, c.oedema ? 1 : 0);
        cv.put(COL_C_PICDO_NOTES, c.picdoNotes);
        cv.put(COL_C_CNS, c.cns);
        cv.put(COL_C_CVS, c.cvs);
        cv.put(COL_C_CHEST, c.chest);
        cv.put(COL_C_PER_ABDOMEN, c.perAbdomen);
        cv.put(COL_C_LOCAL_EXAM, c.localExamination);
        cv.put(COL_C_DIAGNOSIS, c.diagnosis);
        cv.put(COL_C_SPECIAL_REMARKS, c.specialRemarks);
        cv.put(COL_C_DRUGS_GIVEN, c.drugsGiven);
        cv.put(COL_C_BLOOD_REPORT, c.bloodReport);
        cv.put(COL_C_CREATED_AT, createdAt);
        cv.put(COL_C_UPDATED_AT, updatedAt);
        return cv;
    }

    private static String safeString(Cursor cursor, String col) {
        String s = cursor.getString(cursor.getColumnIndexOrThrow(col));
        return s == null ? "" : s;
    }

    private OpdPatientEntity cursorToPatientEntity(Cursor cursor) {
        return new OpdPatientEntity(
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_P_ID)),
                safeString(cursor, COL_P_REG_NO),
                safeString(cursor, COL_P_NAME),
                safeString(cursor, COL_P_AGE),
                safeString(cursor, COL_P_GENDER),
                safeString(cursor, COL_P_PHONE),
                safeString(cursor, COL_P_ADDRESS),
                safeString(cursor, COL_P_SIGNIFICANT_DISEASE),
                safeString(cursor, COL_P_CHIEF_COMPLAINTS),
                safeString(cursor, COL_P_HPI),
                safeString(cursor, COL_P_PAST_HISTORY),
                safeString(cursor, COL_P_DRUG_HISTORY),
                safeString(cursor, COL_P_ALLERGIC_HISTORY),
                safeString(cursor, COL_P_MEDICINE_HISTORY),
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_P_CREATED_AT)),
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_P_UPDATED_AT))
        );
    }

    private OpdCheckupEntity cursorToCheckupEntity(Cursor cursor) {
        return new OpdCheckupEntity(
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_C_ID)),
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_C_PATIENT_ID)),
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_C_NUMBER)),
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_C_DATE)),
                safeString(cursor, COL_C_BP),
                safeString(cursor, COL_C_RBS),
                safeString(cursor, COL_C_PR),
                safeString(cursor, COL_C_SPO2),
                safeString(cursor, COL_C_RR),
                safeString(cursor, COL_C_WEIGHT),
                safeString(cursor, COL_C_TEMP),
                safeString(cursor, COL_C_BUILD),
                safeString(cursor, COL_C_APPEARANCE),
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_C_PALLOR)) == 1,
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_C_ICTERUS)) == 1,
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_C_CYANOSIS)) == 1,
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_C_CLUBBING_DEFORMITY)) == 1,
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_C_OEDEMA)) == 1,
                safeString(cursor, COL_C_PICDO_NOTES),
                safeString(cursor, COL_C_CNS),
                safeString(cursor, COL_C_CVS),
                safeString(cursor, COL_C_CHEST),
                safeString(cursor, COL_C_PER_ABDOMEN),
                safeString(cursor, COL_C_LOCAL_EXAM),
                safeString(cursor, COL_C_DIAGNOSIS),
                safeString(cursor, COL_C_SPECIAL_REMARKS),
                safeString(cursor, COL_C_DRUGS_GIVEN),
                safeString(cursor, COL_C_BLOOD_REPORT),
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_C_CREATED_AT)),
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_C_UPDATED_AT))
        );
    }
}
