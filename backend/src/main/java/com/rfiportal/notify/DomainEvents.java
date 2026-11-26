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
    public record VendorQualified(UUID vendorId) {}
    public record VendorRejected(UUID vendorId) {}
}
