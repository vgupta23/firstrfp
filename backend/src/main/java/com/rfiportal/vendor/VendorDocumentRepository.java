package com.rfiportal.vendor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VendorDocumentRepository extends JpaRepository<VendorDocument, UUID> {

    boolean existsByVendorIdAndDocType(UUID vendorId, DocumentType docType);

    boolean existsByVendorIdAndDocTypeAndUploadedAtAfter(UUID vendorId, DocumentType docType, java.time.Instant after);

    List<VendorDocument> findByVendorIdOrderByUploadedAtDesc(UUID vendorId);

    Optional<VendorDocument> findByIdAndVendorId(UUID id, UUID vendorId);
}
