package com.miqu.android.doctor.model;

import java.time.LocalDate;

public class DoseVisit {
    public final int dayNumber;
    public final LocalDate date;
    public final String label;
    public final String details;

    public DoseVisit(int dayNumber, LocalDate date, String label, String details) {
        this.dayNumber = dayNumber;
        this.date = date;
        this.label = label;
        this.details = details;
    }
}
