package com.rfiportal.response;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubmittedResponseRepository extends JpaRepository<SubmittedResponse, UUID> {

    Optional<SubmittedResponse> findByRfiIdAndVendorId(UUID rfiId, UUID vendorId);

    List<SubmittedResponse> findByRfiIdAndStatusOrderBySubmittedAtAsc(UUID rfiId, ResponseStatus status);

    long countByRfiIdAndStatus(UUID rfiId, ResponseStatus status);

    /** True when a SUBMITTED response to the RFI refers to the file in its submitted answers (what staff may open). */
    @org.springframework.data.jpa.repository.Query(value = "select count(*) > 0 from rfi_responses where rfi_id = ?1 "
            + "and status = 'SUBMITTED' and lower(submitted_json::text) like concat('%attachment:', lower(?2), '%')",
            nativeQuery = true)
    boolean submittedAnswersReference(UUID rfiId, String fileId);

    List<SubmittedResponse> findByVendorIdOrderByUpdatedAtDesc(UUID vendorId);
}
