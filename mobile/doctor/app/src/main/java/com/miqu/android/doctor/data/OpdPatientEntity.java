package com.miqu.android.doctor.data;

public class OpdPatientEntity {
    public long id;
    public String regNo;
    public String name;
    public String age;
    public String gender;
    public String phone;
    public String address;
    public String significantDisease;
    public String chiefComplaints;
    public String hpi;
    public String pastHistory;
    public String drugHistory;
    public String allergicHistory;
    public String medicineHistory;
    public long createdAt;
    public long updatedAt;

    public OpdPatientEntity(
            long id,
            String regNo,
            String name,
            String age,
            String gender,
            String phone,
            String address,
            String significantDisease,
            String chiefComplaints,
            String hpi,
            String pastHistory,
            String drugHistory,
            String allergicHistory,
            String medicineHistory,
            long createdAt,
            long updatedAt) {
        this.id = id;
        this.regNo = regNo;
        this.name = name;
        this.age = age;
        this.gender = gender;
        this.phone = phone;
        this.address = address;
        this.significantDisease = significantDisease;
        this.chiefComplaints = chiefComplaints;
        this.hpi = hpi;
        this.pastHistory = pastHistory;
        this.drugHistory = drugHistory;
        this.allergicHistory = allergicHistory;
        this.medicineHistory = medicineHistory;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
