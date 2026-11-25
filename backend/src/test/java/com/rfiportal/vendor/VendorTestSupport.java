package com.rfiportal.vendor;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import com.rfiportal.user.UserAccount;
import com.rfiportal.user.UserRepository;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

abstract class VendorTestSupport extends AbstractIntegrationTest {

    @Autowired protected ObjectMapper json;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;
    @Autowired protected VendorRepository vendorRepo;
    @Autowired protected TaxIdConverter taxIds;

    protected RequestPostProcessor as(String sub, String role) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("email", sub + "@example.com")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
    }

    protected RequestPostProcessor legal() { return as("sub-vv-legal", "legal_role"); }
    protected RequestPostProcessor admin() { return as("sub-vv-admin", "admin_role"); }
    protected RequestPostProcessor sme() { return as("sub-vv-sme", "sme_role"); }

    /** A vendor with a synced user account and a vendor row in the given status; returns its ids and caller. */
    protected record TestVendor(UUID vendorId, UUID userId, String taxId, RequestPostProcessor caller) {}

    protected TestVendor newVendor(String sub, VendorStatus status) {
        UUID userId = users.findByKeycloakSub(sub)
                .orElseGet(() -> users.saveAndFlush(new UserAccount(UUID.randomUUID(), sub, sub + "@example.com")))
                .getId();
        String taxId = "TX" + ThreadLocalRandom.current().nextLong(100_000_000_000L, 999_999_999_999L);
        Vendor v = new Vendor(UUID.randomUUID(), userId, "Co " + sub, sub + "@example.com");
        v.setTaxId(taxId, taxIds.hash(taxId));
        vendorRepo.saveAndFlush(v);
        jdbc.update("update vendors set status = ? where id = ?", status.name(), v.getId());
        return new TestVendor(v.getId(), userId, taxId, as(sub, "vendor_role"));
    }

    protected VendorStatus statusOf(UUID vendorId) {
        return VendorStatus.valueOf(jdbc.queryForObject("select status from vendors where id = ?", String.class, vendorId));
    }
}
