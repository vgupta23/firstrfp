package com.rfiportal.rfi;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RfiVersionRepository extends JpaRepository<RfiVersion, UUID> {

    java.util.List<RfiVersion> findByRfiIdOrderByVersionNoAsc(UUID rfiId);

    Optional<RfiVersion> findFirstByRfiIdOrderByVersionNoDesc(UUID rfiId);
}
