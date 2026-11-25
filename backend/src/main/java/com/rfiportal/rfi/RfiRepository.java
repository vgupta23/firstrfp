package com.rfiportal.rfi;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RfiRepository extends JpaRepository<Rfi, UUID> {}
