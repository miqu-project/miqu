package com.miqu.android.doctor.model;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

public final class RabiesCalculator {

    private RabiesCalculator() {}

    public static RabiesSchedule calculate(LocalDate dayZeroDate, Double weightKg) {
        // Intradermal (ID) Regimen (Updated Thai Red Cross 2-site: Days 0, 3, 7, 28)
        List<DoseVisit> idVisits = Arrays.asList(
                new DoseVisit(0, dayZeroDate, "Day 0 (Start)", "2 sites (0.1 mL each) in left & right deltoid"),
                new DoseVisit(3, dayZeroDate.plusDays(3), "Day 3", "2 sites (0.1 mL each) in left & right deltoid"),
                new DoseVisit(7, dayZeroDate.plusDays(7), "Day 7", "2 sites (0.1 mL each) in left & right deltoid"),
                new DoseVisit(28, dayZeroDate.plusDays(28), "Day 28", "2 sites (0.1 mL each) in left & right deltoid")
        );

        // Intramuscular (IM) Regimen (Essen 5-dose: Days 0, 3, 7, 14, 28)
        List<DoseVisit> imVisits = Arrays.asList(
                new DoseVisit(0, dayZeroDate, "Day 0 (Start)", "1 standard dose (0.5/1.0 mL) in deltoid (never gluteal)"),
                new DoseVisit(3, dayZeroDate.plusDays(3), "Day 3", "1 standard dose in deltoid"),
                new DoseVisit(7, dayZeroDate.plusDays(7), "Day 7", "1 standard dose in deltoid"),
                new DoseVisit(14, dayZeroDate.plusDays(14), "Day 14", "1 standard dose in deltoid"),
                new DoseVisit(28, dayZeroDate.plusDays(28), "Day 28", "1 standard dose in deltoid")
        );

        // Re-exposure (previously vaccinated with documented complete course)
        List<DoseVisit> reExposureVisits = Arrays.asList(
                new DoseVisit(0, dayZeroDate, "Day 0", "1 dose IM (deltoid) or 1 site ID (0.1 mL). No RIG needed."),
                new DoseVisit(3, dayZeroDate.plusDays(3), "Day 3", "1 dose IM (deltoid) or 1 site ID (0.1 mL). No RIG needed.")
        );

        Double hrig = (weightKg != null && weightKg > 0) ? weightKg * 20.0 : null;
        Double erig = (weightKg != null && weightKg > 0) ? weightKg * 40.0 : null;

        return new RabiesSchedule(idVisits, imVisits, reExposureVisits, hrig, erig);
    }
}
