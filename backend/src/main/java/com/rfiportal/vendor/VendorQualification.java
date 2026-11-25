package com.rfiportal.vendor;

import java.util.UUID;

/** Answers whether the user is a QUALIFIED vendor. Task 8's VendorService takes over this role. */
public interface VendorQualification {
    boolean isQualified(UUID userId);
}
