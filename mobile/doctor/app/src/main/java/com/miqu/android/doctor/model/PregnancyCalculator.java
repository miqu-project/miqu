package com.miqu.android.doctor.model;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;

public final class PregnancyCalculator {

    private PregnancyCalculator() {}

    public static PregnancyResult calculateFromLmp(LocalDate lmpDate, int cycleLengthDays) {
        return calculateFromLmp(lmpDate, cycleLengthDays, LocalDate.now());
    }

    public static PregnancyResult calculateFromLmp(
            LocalDate lmpDate,
            int cycleLengthDays,
            LocalDate today) {
        // Adjusted Naegele's rule: LMP + 280 days + (cycle length - 28 days)
        long cycleAdjustment = cycleLengthDays - 28L;
        LocalDate edd = lmpDate.plusDays(280L + cycleAdjustment);

        long totalDays = Math.max(0L, ChronoUnit.DAYS.between(lmpDate, today));
        int weeks = (int) (totalDays / 7);
        int days = (int) (totalDays % 7);

        int trimester;
        if (totalDays < 98) {
            trimester = 1; // < 14w0d
        } else if (totalDays < 196) {
            trimester = 2; // 14w0d - 27w6d
        } else {
            trimester = 3; // 28w0d+
        }

        int rawPercent = (int) ((totalDays / 280.0) * 100);
        int progressPercent = Math.max(0, Math.min(100, rawPercent));

        List<Milestone> milestones = Arrays.asList(
                new Milestone(
                        "NT Scan & First Trimester Screen",
                        lmpDate.plusWeeks(11),
                        lmpDate.plusWeeks(13).plusDays(6),
                        "Nuchal translucency ultrasound & biochemical screening (11w0d - 13w6d)."),
                new Milestone(
                        "Fetal Anatomy Scan",
                        lmpDate.plusWeeks(18),
                        lmpDate.plusWeeks(22),
                        "Level II detailed structural and anomaly ultrasound (18w0d - 22w0d)."),
                new Milestone(
                        "Glucose Challenge Test (GDM)",
                        lmpDate.plusWeeks(24),
                        lmpDate.plusWeeks(28),
                        "Screening for gestational diabetes mellitus (24w0d - 28w0d)."),
                new Milestone(
                        "Group B Streptococcus (GBS)",
                        lmpDate.plusWeeks(36),
                        lmpDate.plusWeeks(37).plusDays(6),
                        "Vaginal-rectal swab screening for intrapartum prophylaxis (36w0d - 37w6d).")
        );

        return new PregnancyResult(edd, weeks, days, totalDays, trimester, progressPercent, milestones);
    }

    public static PregnancyResult calculateFromUltrasound(
            LocalDate scanDate,
            int scanWeeks,
            int scanDays) {
        return calculateFromUltrasound(scanDate, scanWeeks, scanDays, LocalDate.now());
    }

    public static PregnancyResult calculateFromUltrasound(
            LocalDate scanDate,
            int scanWeeks,
            int scanDays,
            LocalDate today) {
        long totalScanDays = scanWeeks * 7L + scanDays;
        LocalDate impliedLmp = scanDate.minusDays(totalScanDays);
        return calculateFromLmp(impliedLmp, 28, today);
    }
}
