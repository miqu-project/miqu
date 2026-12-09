package com.miqu.android.doctor.model;

import java.util.List;

public class RabiesSchedule {
    public final List<DoseVisit> idVisits;
    public final List<DoseVisit> imVisits;
    public final List<DoseVisit> reExposureVisits;
    public final Double hrigDoseIu;
    public final Double erigDoseIu;

    public RabiesSchedule(
            List<DoseVisit> idVisits,
            List<DoseVisit> imVisits,
            List<DoseVisit> reExposureVisits,
            Double hrigDoseIu,
            Double erigDoseIu) {
        this.idVisits = idVisits;
        this.imVisits = imVisits;
        this.reExposureVisits = reExposureVisits;
        this.hrigDoseIu = hrigDoseIu;
        this.erigDoseIu = erigDoseIu;
    }
}
