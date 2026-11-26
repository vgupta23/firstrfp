package com.rfiportal.vendor;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VendorRepository extends JpaRepository<Vendor, UUID> {
    boolean existsByTaxIdHash(String taxIdHash);

    Optional<Vendor> findByUserId(UUID userId);

    @Query("select count(v) > 0 from Vendor v where v.userId = :userId and v.status = com.rfiportal.vendor.VendorStatus.QUALIFIED "
            + "and (v.qualifiedUntil is null or v.qualifiedUntil > :now)")
    boolean existsActivelyQualified(@Param("userId") UUID userId, @Param("now") java.time.Instant now);

    List<Vendor> findByStatusOrderByCreatedAtDesc(VendorStatus status);

    List<Vendor> findAllByOrderByCreatedAtDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vendor v where v.id = :id")
    Optional<Vendor> findForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vendor v where v.userId = :userId")
    Optional<Vendor> findForUpdateByUserId(@Param("userId") UUID userId);
}
