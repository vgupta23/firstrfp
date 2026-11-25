package com.rfiportal.response;

import com.rfiportal.rfi.RfiStatus;
import java.time.Instant;
import java.util.UUID;
import jakarta.validation.constraints.NotNull;

public final class ResponseDtos {

    private ResponseDtos() {}

    public record SaveRequest(@NotNull String answersJson) {}

    /** What a vendor sees of their own response. */
    public record OwnResponse(UUID id, UUID rfiId, UUID versionId, String answersJson, Instant submittedAt,
            Instant updatedAt) {
        static OwnResponse from(SubmittedResponse r) {
            return new OwnResponse(r.getId(), r.getRfiId(), r.getVersionId(), r.getAnswersJson(), r.getSubmittedAt(),
                    r.getUpdatedAt());
        }
    }

    /** Staff view: vendor legal name only, never tax id or identity data. */
    public record StaffResponse(UUID id, UUID rfiId, UUID vendorId, String vendorName, UUID versionId,
            String answersJson, Instant submittedAt, Instant updatedAt) {
        static StaffResponse from(SubmittedResponse r, String vendorName) {
            return new StaffResponse(r.getId(), r.getRfiId(), r.getVendorId(), vendorName, r.getVersionId(),
                    r.getAnswersJson(), r.getSubmittedAt(), r.getUpdatedAt());
        }
    }

    /** Vendor dashboard row. */
    public record ResponseSummary(UUID rfiId, String rfiNumber, String title, RfiStatus rfiStatus, Instant updatedAt) {}

    /** A vendor's own past response with the frozen survey version it answered (no draft, no staff data). */
    public record OwnResponseDetail(UUID rfiId, String rfiNumber, String title, RfiStatus rfiStatus, Instant closeAt,
            UUID versionId, int versionNo, String surveyJson, String answersJson, Instant submittedAt,
            Instant updatedAt) {}
}
