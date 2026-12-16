package com.miqu.android.doctor.data;

import java.util.ArrayList;
import java.util.List;

public class OpdCheckupEntity {
    public long id;
    public long patientId;
    public int checkupNumber;
    public long checkupDate;
    // General Examination & NCD Vitals
    public String bp;
    public String rbs;
    public String pr;
    public String spo2;
    public String rr;
    public String weight;
    public String temp;
    public String build;
    public String appearance;
    // PICDO
    public boolean pallor;
    public boolean icterus;
    public boolean cyanosis;
    public boolean clubbingDeformity;
    public boolean oedema;
    public String picdoNotes;
    // Systemic Examination
    public String cns;
    public String cvs;
    public String chest;
    public String perAbdomen;
    // Local, Diagnosis, Remarks, Drugs, Blood Report
    public String localExamination;
    public String diagnosis;
    public String specialRemarks;
    public String drugsGiven;
    public String bloodReport;
    public long createdAt;
    public long updatedAt;

    public OpdCheckupEntity(
            long id,
            long patientId,
            int checkupNumber,
            long checkupDate,
            String bp,
            String rbs,
            String pr,
            String spo2,
            String rr,
            String weight,
            String temp,
            String build,
            String appearance,
            boolean pallor,
            boolean icterus,
            boolean cyanosis,
            boolean clubbingDeformity,
            boolean oedema,
            String picdoNotes,
            String cns,
            String cvs,
            String chest,
            String perAbdomen,
            String localExamination,
            String diagnosis,
            String specialRemarks,
            String drugsGiven,
            String bloodReport,
            long createdAt,
            long updatedAt) {
        this.id = id;
        this.patientId = patientId;
        this.checkupNumber = checkupNumber;
        this.checkupDate = checkupDate;
        this.bp = bp;
        this.rbs = rbs;
        this.pr = pr;
        this.spo2 = spo2;
        this.rr = rr;
        this.weight = weight;
        this.temp = temp;
        this.build = build;
        this.appearance = appearance;
        this.pallor = pallor;
        this.icterus = icterus;
        this.cyanosis = cyanosis;
        this.clubbingDeformity = clubbingDeformity;
        this.oedema = oedema;
        this.picdoNotes = picdoNotes;
        this.cns = cns;
        this.cvs = cvs;
        this.chest = chest;
        this.perAbdomen = perAbdomen;
        this.localExamination = localExamination;
        this.diagnosis = diagnosis;
        this.specialRemarks = specialRemarks;
        this.drugsGiven = drugsGiven;
        this.bloodReport = bloodReport;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public String picdoSummary() {
        List<String> flags = new ArrayList<>();
        if (pallor) flags.add("Pallor (+)");
        if (icterus) flags.add("Icterus (+)");
        if (cyanosis) flags.add("Cyanosis (+)");
        if (clubbingDeformity) flags.add("Clubbing/Deformity (+)");
        if (oedema) flags.add("Oedema (+)");

        boolean hasFlags = !flags.isEmpty();
        boolean hasNotes = picdoNotes != null && !picdoNotes.trim().isEmpty();
        if (hasFlags && hasNotes) {
            return String.join(", ", flags) + " — " + picdoNotes;
        } else if (hasFlags) {
            return String.join(", ", flags);
        } else if (hasNotes) {
            return picdoNotes;
        }
        return "";
    }
}
