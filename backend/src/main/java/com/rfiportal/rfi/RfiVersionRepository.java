package com.rfiportal.rfi;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RfiVersionRepository extends JpaRepository<RfiVersion, UUID> {

    Optional<RfiVersion> findFirstByRfiIdOrderByVersionNoDesc(UUID rfiId);
}
