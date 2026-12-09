package com.miqu.android.doctor;

import com.miqu.android.doctor.model.RabiesCalculator;
import com.miqu.android.doctor.model.RabiesSchedule;

import org.junit.Test;

import java.time.LocalDate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class RabiesCalculatorTest {

    @Test
    public void testRabiesSchedules() {
        LocalDate day0 = LocalDate.of(2026, 6, 1);
        RabiesSchedule schedule = RabiesCalculator.calculate(day0, 60.0);

        assertEquals(4, schedule.idVisits.size());
        assertEquals(LocalDate.of(2026, 6, 1), schedule.idVisits.get(0).date);
        assertEquals(LocalDate.of(2026, 6, 4), schedule.idVisits.get(1).date);
        assertEquals(LocalDate.of(2026, 6, 8), schedule.idVisits.get(2).date);
        assertEquals(LocalDate.of(2026, 6, 29), schedule.idVisits.get(3).date);

        assertEquals(5, schedule.imVisits.size());
        assertEquals(LocalDate.of(2026, 6, 1), schedule.imVisits.get(0).date);
        assertEquals(LocalDate.of(2026, 6, 4), schedule.imVisits.get(1).date);
        assertEquals(LocalDate.of(2026, 6, 8), schedule.imVisits.get(2).date);
        assertEquals(LocalDate.of(2026, 6, 15), schedule.imVisits.get(3).date);
        assertEquals(LocalDate.of(2026, 6, 29), schedule.imVisits.get(4).date);

        assertEquals(2, schedule.reExposureVisits.size());
        assertEquals(LocalDate.of(2026, 6, 1), schedule.reExposureVisits.get(0).date);
        assertEquals(LocalDate.of(2026, 6, 4), schedule.reExposureVisits.get(1).date);

        assertNotNull(schedule.hrigDoseIu);
        assertNotNull(schedule.erigDoseIu);
        assertEquals(1200.0, schedule.hrigDoseIu, 0.01);
        assertEquals(2400.0, schedule.erigDoseIu, 0.01);
    }

    @Test
    public void testNullOrZeroWeight() {
        LocalDate day0 = LocalDate.of(2026, 6, 1);
        RabiesSchedule schedule = RabiesCalculator.calculate(day0, null);
        assertNull(schedule.hrigDoseIu);
        assertNull(schedule.erigDoseIu);

        RabiesSchedule scheduleZero = RabiesCalculator.calculate(day0, 0.0);
        assertNull(scheduleZero.hrigDoseIu);
        assertNull(scheduleZero.erigDoseIu);
    }
}
