package com.miqu.android.doctor.data;

public class OpdPatientSummary {
    public final OpdPatientEntity patient;
    public final int checkupCount;
    public final String lastDiagnosis;
    public final Long lastCheckupAt;

    public OpdPatientSummary(
            OpdPatientEntity patient,
            int checkupCount,
            String lastDiagnosis,
            Long lastCheckupAt) {
        this.patient = patient;
        this.checkupCount = checkupCount;
        this.lastDiagnosis = lastDiagnosis;
        this.lastCheckupAt = lastCheckupAt;
    }
}
