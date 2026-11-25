package com.rfiportal.rfi;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RfiRepository extends JpaRepository<Rfi, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Rfi r where r.id = :id")
    Optional<Rfi> findForUpdate(@Param("id") UUID id);

    List<Rfi> findByStatusNotOrderByCreatedAtDesc(RfiStatus status);

    List<Rfi> findByStatusOrderByCreatedAtDesc(RfiStatus status);
}
