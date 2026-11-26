package com.rfiportal.rfi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AddendumRepository extends JpaRepository<Addendum, UUID> {

    List<Addendum> findByRfiIdOrderByNumberAsc(UUID rfiId);

    List<Addendum> findByRfiIdAndStatusOrderByNumberAsc(UUID rfiId, AddendumStatus status);

    @Query("select a.rfiId from Addendum a where a.id = :id")
    Optional<UUID> findRfiId(@Param("id") UUID id);

    @Query("select coalesce(max(a.number), 0) from Addendum a where a.rfiId = :rfiId")
    int maxNumber(@Param("rfiId") UUID rfiId);
}
