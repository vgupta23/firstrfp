package com.rfiportal.vendor;

import com.rfiportal.user.UserAccount;
import com.rfiportal.user.UserRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Writes the UserAccount, Vendor and owners in a single transaction. */
@Component
class VendorRegistrationPersister {

    private final UserRepository users;
    private final VendorRepository vendors;
    private final TaxIdConverter taxIds;

    VendorRegistrationPersister(UserRepository users, VendorRepository vendors, TaxIdConverter taxIds) {
        this.users = users;
        this.vendors = vendors;
        this.taxIds = taxIds;
    }

    @Transactional
    UUID persist(String keycloakSub, String email, VendorRegistrationRequest r) {
        UserAccount user = users.saveAndFlush(new UserAccount(UUID.randomUUID(), keycloakSub, email));
        var ca = r.competentAuthority();
        Vendor v = new Vendor(UUID.randomUUID(), user.getId(), r.legalName().trim(), email);
        v.setCompanyDetails(r.dba(), r.entityType(), r.duns(), r.yearEstablished(), r.employeeRange(), r.naics(),
                r.website());
        v.setTaxId(r.taxId(), taxIds.hash(r.taxId()));
        v.setCompetentAuthority(ca.firstName(), ca.lastName(), ca.title(), ca.phone());
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("registeredAddress", r.registeredAddress());
        if (r.mailingAddress() != null) {
            profile.put("mailingAddress", r.mailingAddress());
        }
        v.setProfile(profile);
        r.owners().forEach(o -> v.getOwners().add(new Owner(o.name(), o.title(), o.ownershipPercent())));
        vendors.saveAndFlush(v);
        return v.getId();
    }
}
