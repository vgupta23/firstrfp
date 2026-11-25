package com.rfiportal.vendor;

import java.util.UUID;

/** Answers whether the user is a QUALIFIED vendor. Implemented by VendorService. */
public interface VendorQualification {
    boolean isQualified(UUID userId);
}
