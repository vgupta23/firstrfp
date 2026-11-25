package com.rfiportal.user;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<UserAccount, UUID> {
    Optional<UserAccount> findByKeycloakSub(String keycloakSub);

    boolean existsByKeycloakSub(String keycloakSub);

    boolean existsByEmailIgnoreCase(String email);
}
