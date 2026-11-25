package com.rfiportal.vendor;

import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.keycloak.KeycloakUserExistsException;
import com.rfiportal.keycloak.KeycloakUserInfo;
import com.rfiportal.user.UserRepository;
import jakarta.annotation.PreDestroy;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

/**
 * submit() only enqueues the work (or runs it inline when rfi.registration.async=false, used by tests) so that the
 * HTTP response is the same constant 202 for every outcome and takes the same time. The work itself:
 * duplicate checks, create the Keycloak user, write DB rows (one transaction), then (after commit) send the
 * set-password email. Failures are compensated and logged at ERROR; the caller never sees them.
 */
@Service
public class VendorRegistrationService {

    private static final Logger log = LoggerFactory.getLogger(VendorRegistrationService.class);

    private final KeycloakAdminClient keycloak;
    private final UserRepository users;
    private final VendorRepository vendors;
    private final TaxIdConverter taxIds;
    private final VendorRegistrationPersister persister;
    private final Executor executor;
    private final ThreadPoolTaskExecutor pool;

    public VendorRegistrationService(KeycloakAdminClient keycloak, UserRepository users, VendorRepository vendors,
            TaxIdConverter taxIds, VendorRegistrationPersister persister,
            @Value("${rfi.registration.async:true}") boolean async,
            @Value("${rfi.registration.pool-size:2}") int poolSize,
            @Value("${rfi.registration.queue-capacity:50}") int queueCapacity) {
        this.keycloak = keycloak;
        this.users = users;
        this.vendors = vendors;
        this.taxIds = taxIds;
        this.persister = persister;
        if (async) {
            pool = new ThreadPoolTaskExecutor();
            pool.setThreadNamePrefix("vendor-registration-");
            pool.setCorePoolSize(poolSize);
            pool.setMaxPoolSize(poolSize);
            pool.setQueueCapacity(queueCapacity);
            pool.initialize();
            executor = pool;
        } else {
            pool = null;
            executor = new SyncTaskExecutor();
        }
    }

    @PreDestroy
    void shutdown() {
        if (pool != null) {
            pool.shutdown();
        }
    }

    /** Throws RegistrationUnavailableException when the work queue is full. */
    public void submit(VendorRegistrationRequest req) {
        try {
            executor.execute(() -> {
                try {
                    process(req);
                } catch (RuntimeException e) {
                    log.error("Vendor registration failed", e);
                }
            });
        } catch (RejectedExecutionException e) {
            throw new RegistrationUnavailableException("Registration queue is full", e);
        }
    }

    void process(VendorRegistrationRequest req) {
        String email = req.competentAuthority().email().trim().toLowerCase(Locale.ROOT);
        if (vendors.existsByTaxIdHash(taxIds.hash(req.taxId()))) {
            log.info("Vendor registration ignored: duplicate tax id");
            return;
        }
        Optional<KeycloakUserInfo> existing = keycloak.findUserByEmail(email);
        if (users.existsByEmailIgnoreCase(email)) {
            // already registered: if the account was never activated, help the mailbox owner by re-sending the link
            existing.filter(KeycloakUserInfo::hasPendingActions).ifPresent(u -> resendQuietly(u.id()));
            return;
        }
        if (existing.isPresent()) {
            KeycloakUserInfo orphan = existing.get();
            if (!(orphan.hasPendingActions() && orphan.isVendorOnly())) {
                log.info("Vendor registration ignored: email already has a Keycloak account");
                return;
            }
            // a vendor account that was never completed and has no local record: replace it
            log.warn("Deleting orphaned never-activated Keycloak vendor user {}", orphan.id());
            keycloak.deleteUser(orphan.id());
        }
        String kcId;
        try {
            kcId = keycloak.createVendorUser(email, req.competentAuthority().firstName(),
                    req.competentAuthority().lastName());
        } catch (KeycloakUserExistsException e) {
            log.info("Vendor registration ignored: Keycloak reports the user already exists");
            return;
        }
        try {
            persister.persist(kcId, email, req);
        } catch (RuntimeException e) {
            deleteQuietly(kcId);
            if (e instanceof DataIntegrityViolationException && isDuplicate(email, req.taxId())) {
                log.info("Vendor registration lost a race with an identical registration");
                return;
            }
            throw e;
        }
        resendQuietly(kcId);
    }

    private boolean isDuplicate(String email, String taxId) {
        return vendors.existsByTaxIdHash(taxIds.hash(taxId)) || users.existsByEmailIgnoreCase(email);
    }

    private void resendQuietly(String kcId) {
        try {
            keycloak.sendSetPasswordEmail(kcId);
        } catch (RuntimeException e) {
            log.error("Set-password email for Keycloak user {} failed", kcId, e);
        }
    }

    private void deleteQuietly(String kcId) {
        try {
            keycloak.deleteUser(kcId);
        } catch (RuntimeException e) {
            log.error("Could not delete orphaned Keycloak user {}", kcId, e);
        }
    }
}
