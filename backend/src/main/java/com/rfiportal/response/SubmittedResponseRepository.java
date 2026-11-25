package com.rfiportal.response;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubmittedResponseRepository extends JpaRepository<SubmittedResponse, UUID> {

    Optional<SubmittedResponse> findByRfiIdAndVendorId(UUID rfiId, UUID vendorId);

    List<SubmittedResponse> findByRfiIdOrderBySubmittedAtAsc(UUID rfiId);

    List<SubmittedResponse> findByVendorIdOrderByUpdatedAtDesc(UUID vendorId);
}
