package com.miqu.android.doctor.data

data class OpdCheckupEntity(
    val id: Long = 0L,
    val patientId: Long,
    val checkupNumber: Int,
    val checkupDate: Long = System.currentTimeMillis(),
    // General Examination
    val bp: String = "",
    val pr: String = "",
    val spo2: String = "",
    val rr: String = "",
    val weight: String = "",
    val temp: String = "",
    val build: String = "",
    val appearance: String = "",
    // PICDO
    val pallor: Boolean = false,
    val icterus: Boolean = false,
    val cyanosis: Boolean = false,
    val clubbingDeformity: Boolean = false,
    val oedema: Boolean = false,
    val picdoNotes: String = "",
    // Systemic Examination
    val cns: String = "",
    val cvs: String = "",
    val chest: String = "",
    val perAbdomen: String = "",
    // Local, Diagnosis, Remarks, Drugs
    val localExamination: String = "",
    val diagnosis: String = "",
    val specialRemarks: String = "",
    val drugsGiven: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun picdoSummary(): String {
        val flags = buildList {
            if (pallor) add("Pallor (+)")
            if (icterus) add("Icterus (+)")
            if (cyanosis) add("Cyanosis (+)")
            if (clubbingDeformity) add("Clubbing/Deformity (+)")
            if (oedema) add("Oedema (+)")
        }
        return when {
            flags.isNotEmpty() && picdoNotes.isNotBlank() -> "${flags.joinToString(", ")} — $picdoNotes"
            flags.isNotEmpty() -> flags.joinToString(", ")
            picdoNotes.isNotBlank() -> picdoNotes
            else -> ""
        }
    }
}
