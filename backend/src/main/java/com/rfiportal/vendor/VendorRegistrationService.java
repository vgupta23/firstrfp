package com.rfiportal.vendor;

import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.user.UserRepository;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Order: duplicate check, create Keycloak user, write DB rows (one transaction), then (after commit) send the
 * set-password email. Duplicates are silently ignored so the HTTP response never reveals them.
 */
@Service
public class VendorRegistrationService {

    private static final Logger log = LoggerFactory.getLogger(VendorRegistrationService.class);

    private final KeycloakAdminClient keycloak;
    private final UserRepository users;
    private final VendorRepository vendors;
    private final TaxIdConverter taxIds;
    private final VendorRegistrationPersister persister;

    public VendorRegistrationService(KeycloakAdminClient keycloak, UserRepository users, VendorRepository vendors,
            TaxIdConverter taxIds, VendorRegistrationPersister persister) {
        this.keycloak = keycloak;
        this.users = users;
        this.vendors = vendors;
        this.taxIds = taxIds;
        this.persister = persister;
    }

    public void register(VendorRegistrationRequest req) {
        String email = req.competentAuthority().email().trim().toLowerCase(Locale.ROOT);
        if (isDuplicate(email, req.taxId())) {
            log.info("Vendor registration ignored: duplicate email or tax id");
            return;
        }
        String kcId;
        try {
            kcId = keycloak.createVendorUser(email, req.competentAuthority().firstName(),
                    req.competentAuthority().lastName());
        } catch (RuntimeException e) {
            throw new RegistrationUnavailableException("Keycloak user creation failed", e);
        }
        try {
            persister.persist(kcId, email, req);
        } catch (RuntimeException e) {
            deleteQuietly(kcId);
            if (e instanceof DataIntegrityViolationException && isDuplicate(email, req.taxId())) {
                log.info("Vendor registration lost a race with an identical registration");
                return;
            }
            throw new RegistrationUnavailableException("Vendor registration could not be saved", e);
        }
        try {
            keycloak.sendSetPasswordEmail(kcId);
        } catch (RuntimeException e) {
            log.error("Vendor {} registered but the set-password email failed", kcId, e);
        }
    }

    private boolean isDuplicate(String email, String taxId) {
        return vendors.existsByTaxIdHash(taxIds.hash(taxId))
                || users.existsByEmailIgnoreCase(email)
                || keycloakHasUser(email);
    }

    private boolean keycloakHasUser(String email) {
        try {
            return keycloak.findUserIdByEmail(email).isPresent();
        } catch (RuntimeException e) {
            throw new RegistrationUnavailableException("Keycloak lookup failed", e);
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
