package com.rfiportal.rfi;

import java.time.Instant;
import java.util.UUID;

public record RfiResponse(
        UUID id,
        String rfiNumber,
        String title,
        String description,
        RfiStatus status,
        UUID createdBy,
        String surveyJson,
        Instant createdAt,
        Instant closeAt,
        String lastReturnComment) {

    public static RfiResponse from(Rfi r) {
        return new RfiResponse(r.getId(), r.getRfiNumber(), r.getTitle(), r.getDescription(), r.getStatus(),
                r.getCreatedBy(), r.getSurveyJson(), r.getCreatedAt(), r.getCloseAt(), r.getLastReturnComment());
    }
}
