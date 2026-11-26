package com.rfiportal.notify;

import java.util.UUID;

/** Domain events published inside the originating transaction; listeners (Task 10) use AFTER_COMMIT. */
public final class DomainEvents {

    private DomainEvents() {}

    public record RfiSubmitted(UUID rfiId) {}
    public record RfiApproved(UUID rfiId) {}
    public record RfiReturned(UUID rfiId) {}
    public record RfiPublished(UUID rfiId) {}
    public record RfiClosed(UUID rfiId) {}
    /** One batch per (RFI, kind): kind is "3D" or "1D"; vendorIds are the vendors whose reminder_log row was just inserted. */
    public record DeadlineReminders(UUID rfiId, String kind, java.util.List<UUID> vendorIds) {}
    /** A vendor submitted (or re-submitted) a response; firstSubmission is true only the first time it ever became SUBMITTED. */
    public record ResponseSubmitted(UUID rfiId, UUID vendorId, boolean firstSubmission) {}
    public record AddendumSubmitted(UUID rfiId, UUID addendumId) {}
    public record AddendumReturned(UUID rfiId, UUID addendumId) {}
    /** Published (approved) addendum: every qualified vendor is told; the RFI creator too. */
    public record AddendumPublished(UUID rfiId, UUID addendumId) {}
    /** A vendor asked a question; only the RFI creator is told. */
    public record ClarificationAsked(UUID rfiId, UUID clarificationId) {}
    /** An answer was published; vendors are emailed only when firstPublication (first answer or republish after unpublish). */
    public record ClarificationAnswered(UUID rfiId, UUID clarificationId, boolean firstPublication) {}
    public record VendorQualified(UUID vendorId) {}
    public record VendorRejected(UUID vendorId) {}
    /** A QUALIFIED vendor passed qualifiedUntil and moved to EXPIRED. */
    public record VendorExpired(UUID vendorId) {}
    /** One vendor's qualification is within 30 days of expiring; published once per qualification. */
    public record QualificationExpiring(UUID vendorId, java.time.Instant qualifiedUntil) {}
    /** One per job run: every vendor that was just warned, so Legal gets a single batch email. */
    public record QualificationsExpiring(java.util.List<UUID> vendorIds) {}
}
