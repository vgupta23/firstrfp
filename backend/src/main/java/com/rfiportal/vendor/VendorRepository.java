package com.rfiportal.vendor;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VendorRepository extends JpaRepository<Vendor, UUID> {
    boolean existsByTaxIdHash(String taxIdHash);
}
