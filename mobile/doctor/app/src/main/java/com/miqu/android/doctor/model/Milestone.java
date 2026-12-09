package com.miqu.android.doctor.model;

import java.time.LocalDate;

public class Milestone {
    public final String title;
    public final LocalDate windowStart;
    public final LocalDate windowEnd;
    public final String description;

    public Milestone(String title, LocalDate windowStart, LocalDate windowEnd, String description) {
        this.title = title;
        this.windowStart = windowStart;
        this.windowEnd = windowEnd;
        this.description = description;
    }
}
