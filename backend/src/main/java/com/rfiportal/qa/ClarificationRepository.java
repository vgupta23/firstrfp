package com.rfiportal.qa;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClarificationRepository extends JpaRepository<Clarification, UUID> {

    @Query("select c.rfiId from Clarification c where c.id = :id")
    Optional<UUID> findRfiId(@Param("id") UUID id);

    List<Clarification> findByRfiIdOrderByAskedAtDesc(UUID rfiId);

    List<Clarification> findByRfiIdAndStatusOrderByAnsweredAtDesc(UUID rfiId, ClarificationStatus status);

    List<Clarification> findByRfiIdAndAskedByVendorIdOrderByAskedAtDesc(UUID rfiId, UUID vendorId);

    long countByRfiIdAndAskedByVendorId(UUID rfiId, UUID vendorId);
}
