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
    /** kind is "3D" or "1D". */
    public record DeadlineReminder(UUID rfiId, UUID vendorId, String kind) {}
    public record ResponseReceived(UUID rfiId, UUID vendorId) {}
    public record VendorQualified(UUID vendorId) {}
    public record VendorRejected(UUID vendorId) {}
}
