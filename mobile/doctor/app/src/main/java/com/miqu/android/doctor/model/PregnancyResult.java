package com.miqu.android.doctor.model;

import java.time.LocalDate;
import java.util.List;

public class PregnancyResult {
    public final LocalDate edd;
    public final int gestationalWeeks;
    public final int gestationalDays;
    public final long totalDays;
    public final int trimester; // 1, 2, or 3
    public final int progressPercent;
    public final List<Milestone> milestones;

    public PregnancyResult(
            LocalDate edd,
            int gestationalWeeks,
            int gestationalDays,
            long totalDays,
            int trimester,
            int progressPercent,
            List<Milestone> milestones) {
        this.edd = edd;
        this.gestationalWeeks = gestationalWeeks;
        this.gestationalDays = gestationalDays;
        this.totalDays = totalDays;
        this.trimester = trimester;
        this.progressPercent = progressPercent;
        this.milestones = milestones;
    }
}
