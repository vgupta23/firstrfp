package com.rfiportal.response;

import com.rfiportal.rfi.RfiStatus;
import java.time.Instant;
import java.util.UUID;
import jakarta.validation.constraints.NotNull;

public final class ResponseDtos {

    private ResponseDtos() {}

    public record SaveRequest(@NotNull String answersJson) {}

    /** Optional body of the submit call: answers saved as the draft first. */
    public record SubmitRequest(String answersJson) {}

    /** What a vendor sees of their own response: the draft, their last submitted version, its status and whether it differs from what was submitted. */
    public record OwnResponse(UUID id, UUID rfiId, UUID versionId, String draftJson, String submittedJson,
            ResponseStatus status, Instant submittedAt, Instant updatedAt, boolean hasUnsubmittedChanges) {
        static OwnResponse from(SubmittedResponse r, boolean differs) {
            return new OwnResponse(r.getId(), r.getRfiId(), r.getVersionId(), r.getDraftJson(),
                    r.getSubmittedJson(), r.getStatus(), r.getSubmittedAt(), r.getUpdatedAt(), differs);
        }
    }

    /** Staff view: the last SUBMITTED version only, vendor legal name only, never tax id, identity data or the draft. */
    public record StaffResponse(UUID id, UUID rfiId, UUID vendorId, String vendorName, UUID versionId,
            String submittedJson, Instant submittedAt, Instant updatedAt) {
        static StaffResponse from(SubmittedResponse r, String vendorName) {
            return new StaffResponse(r.getId(), r.getRfiId(), r.getVendorId(), vendorName, r.getVersionId(),
                    r.getSubmittedJson(), r.getSubmittedAt(), r.getUpdatedAt());
        }
    }

    /** Vendor dashboard row. */
    public record ResponseSummary(UUID rfiId, String rfiNumber, String title, RfiStatus rfiStatus,
            ResponseStatus status, Instant submittedAt, Instant updatedAt) {}

    /**
     * A vendor's own past response with the frozen survey version it answered. answersJson is the submitted version
     * if there is one, else the draft; status says which state the response is in.
     */
    public record OwnResponseDetail(UUID rfiId, String rfiNumber, String title, RfiStatus rfiStatus, Instant closeAt,
            UUID versionId, int versionNo, String surveyJson, String answersJson, ResponseStatus status,
            Instant submittedAt, Instant updatedAt) {}
}
