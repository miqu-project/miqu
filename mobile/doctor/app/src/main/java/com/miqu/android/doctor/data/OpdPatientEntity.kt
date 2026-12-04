package com.miqu.android.doctor.data

data class OpdPatientEntity(
    val id: Long = 0L,
    val regNo: String = "",
    val name: String,
    val age: String = "",
    val gender: String = "",
    val phone: String = "",
    val address: String = "",
    val chiefComplaints: String = "",
    val hpi: String = "",
    val pastHistory: String = "",
    val drugHistory: String = "",
    val allergicHistory: String = "",
    val medicineHistory: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class OpdPatientSummary(
    val patient: OpdPatientEntity,
    val checkupCount: Int,
    val lastDiagnosis: String,
    val lastCheckupAt: Long?
)
