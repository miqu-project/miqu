package com.miqu.android.doctor;

import com.miqu.android.doctor.model.PregnancyCalculator;
import com.miqu.android.doctor.model.PregnancyResult;

import org.junit.Test;

import java.time.LocalDate;

import static org.junit.Assert.assertEquals;

public class PregnancyCalculatorTest {

    @Test
    public void testStandardLmpCalculation() {
        LocalDate lmp = LocalDate.of(2026, 1, 1);
        LocalDate today = LocalDate.of(2026, 3, 12);
        PregnancyResult result = PregnancyCalculator.calculateFromLmp(lmp, 28, today);

        assertEquals(LocalDate.of(2026, 10, 8), result.edd);
        assertEquals(10, result.gestationalWeeks);
        assertEquals(0, result.gestationalDays);
        assertEquals(1, result.trimester);
    }

    @Test
    public void testAdjustedCycleCalculation() {
        LocalDate lmp = LocalDate.of(2026, 1, 1);
        PregnancyResult result = PregnancyCalculator.calculateFromLmp(lmp, 32, lmp);
        assertEquals(LocalDate.of(2026, 10, 12), result.edd);

        PregnancyResult resultShort = PregnancyCalculator.calculateFromLmp(lmp, 26, lmp);
        assertEquals(LocalDate.of(2026, 10, 6), resultShort.edd);
    }

    @Test
    public void testUltrasoundDatingCalculation() {
        LocalDate scanDate = LocalDate.of(2026, 4, 1);
        PregnancyResult result = PregnancyCalculator.calculateFromUltrasound(scanDate, 12, 0, scanDate);

        assertEquals(LocalDate.of(2026, 10, 14), result.edd);
        assertEquals(12, result.gestationalWeeks);
        assertEquals(0, result.gestationalDays);
    }
}
