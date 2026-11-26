package com.rfiportal.vendor;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "vendors")
public class Vendor {

    @Id
    private UUID id;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "company_name", nullable = false)
    private String legalName;

    @Column(name = "contact_email", nullable = false)
    private String contactEmail;

    @Enumerated(EnumType.STRING)
    private VendorStatus status = VendorStatus.REGISTERED;

    @Column(name = "qualified_until")
    private Instant qualifiedUntil;

    @Column(name = "expired_at")
    private Instant expiredAt;

    /** When the vendor was last rejected (null unless currently REJECTED); the retention clock for its documents. */
    @Column(name = "rejected_at")
    private Instant rejectedAt;

    @Column(name = "expiry_warning_sent_at")
    private Instant expiryWarningSentAt;

    @Column(name = "decision_note")
    private String decisionNote;

    /** Holds registeredAddress and mailingAddress. */
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> profile = Map.of();

    private String dba;

    @Column(name = "entity_type")
    private String entityType;

    @Convert(converter = TaxIdConverter.class)
    @Column(name = "tax_id_enc")
    private String taxId;

    @Column(name = "tax_id_hash")
    private String taxIdHash;

    @Column(name = "tax_id_last4")
    private String taxIdLast4;

    private String duns;

    @Column(name = "year_established")
    private Integer yearEstablished;

    @Column(name = "employee_range")
    private String employeeRange;

    private String naics;

    private String website;

    @Column(name = "ca_first_name")
    private String caFirstName;

    @Column(name = "ca_last_name")
    private String caLastName;

    @Column(name = "ca_title")
    private String caTitle;

    @Column(name = "ca_phone")
    private String caPhone;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "vendor_id", nullable = false)
    private List<Owner> owners = new ArrayList<>();

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Vendor() {}

    public Vendor(UUID id, UUID userId, String legalName, String contactEmail) {
        this.id = id;
        this.userId = userId;
        this.legalName = legalName;
        this.contactEmail = contactEmail;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getLegalName() { return legalName; }
    public String getContactEmail() { return contactEmail; }
    public VendorStatus getStatus() { return status; }
    public String getDecisionNote() { return decisionNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getQualifiedUntil() { return qualifiedUntil; }
    public Instant getExpiredAt() { return expiredAt; }
    public Instant getRejectedAt() { return rejectedAt; }
    public Instant getExpiryWarningSentAt() { return expiryWarningSentAt; }

    /**
     * True when the vendor may act as a qualified vendor right now: status QUALIFIED and not past qualifiedUntil.
     * A null qualifiedUntil (qualified before expiry existed) never expires. This is the single Java check; the SQL
     * twin is {@link VendorQualification#activeSql}.
     */
    public boolean isActivelyQualified(Instant now) {
        return status == VendorStatus.QUALIFIED && (qualifiedUntil == null || qualifiedUntil.isAfter(now));
    }

    /** A new qualification: sets the date and clears the previous expiry/warning state. */
    public void grantQualification(Instant until) {
        this.qualifiedUntil = until;
        this.expiredAt = null;
        this.expiryWarningSentAt = null;
    }

    public void recordExpiry(Instant at) { this.expiredAt = at; }

    public void recordExpiryWarning(Instant at) { this.expiryWarningSentAt = at; }
    public Map<String, Object> getProfile() { return profile; }
    public String getDba() { return dba; }
    public String getEntityType() { return entityType; }
    /** Decrypted; internal use only, never put into an API response. */
    @JsonIgnore
    public String getTaxId() { return taxId; }
    public String getTaxIdLast4() { return taxIdLast4; }
    public String getDuns() { return duns; }
    public Integer getYearEstablished() { return yearEstablished; }
    public String getEmployeeRange() { return employeeRange; }
    public String getNaics() { return naics; }
    public String getWebsite() { return website; }
    public String getCaFirstName() { return caFirstName; }
    public String getCaLastName() { return caLastName; }
    public String getCaTitle() { return caTitle; }
    public String getCaPhone() { return caPhone; }
    public List<Owner> getOwners() { return owners; }

    public void changeStatus(VendorStatus status, String decisionNote, Instant now) {
        this.status = status;
        this.decisionNote = decisionNote;
        this.updatedAt = now;
        this.rejectedAt = status == VendorStatus.REJECTED ? now : null;
    }

    public void touch(Instant now) { this.updatedAt = now; }

    public void setLegalName(String legalName) { this.legalName = legalName; }

    public void setProfile(Map<String, Object> profile) { this.profile = profile; }

    public void setCompanyDetails(String dba, String entityType, String duns, Integer yearEstablished,
            String employeeRange, String naics, String website) {
        this.dba = dba;
        this.entityType = entityType;
        this.duns = duns;
        this.yearEstablished = yearEstablished;
        this.employeeRange = employeeRange;
        this.naics = naics;
        this.website = website;
    }

    public void setTaxId(String plain, String hash) {
        String digits = TaxIdConverter.normalise(plain);
        this.taxId = plain.trim();
        this.taxIdHash = hash;
        this.taxIdLast4 = digits.substring(Math.max(0, digits.length() - 4));
    }

    public void setCompetentAuthority(String firstName, String lastName, String title, String phone) {
        this.caFirstName = firstName;
        this.caLastName = lastName;
        this.caTitle = title;
        this.caPhone = phone;
    }
}
