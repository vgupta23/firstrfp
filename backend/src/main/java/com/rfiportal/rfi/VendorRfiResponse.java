package com.rfiportal.rfi;

import java.time.Instant;
import java.util.UUID;

/** Vendor-facing view: deliberately omits createdBy, audit data and the draft survey. */
public record VendorRfiResponse(
        UUID id,
        String rfiNumber,
        String title,
        String description,
        String surveyJson,
        Instant closeAt,
        RfiStatus status) {

    static VendorRfiResponse of(Rfi r, RfiVersion v) {
        return new VendorRfiResponse(r.getId(), r.getRfiNumber(), r.getTitle(), r.getDescription(),
                v.getSurveyJson(), r.getCloseAt(), r.getStatus());
    }
}
