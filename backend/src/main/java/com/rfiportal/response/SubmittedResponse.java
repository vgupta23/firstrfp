package com.rfiportal.response;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A vendor's answers to one RFI (one row per rfi and vendor), bound to the RFI version they first answered. */
@Entity
@Table(name = "rfi_responses")
public class SubmittedResponse {

    @Id
    private UUID id;

    @Column(name = "rfi_id", nullable = false, updatable = false)
    private UUID rfiId;

    @Column(name = "version_id", updatable = false)
    private UUID versionId;

    @Column(name = "vendor_id", nullable = false, updatable = false)
    private UUID vendorId;

    /** What the vendor is editing; autosaved. Null only for rows that never had a draft. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft_json", columnDefinition = "jsonb")
    private String draftJson;

    /** The last submitted version, the only thing staff ever see. Kept (hidden) after a withdrawal. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "submitted_json", columnDefinition = "jsonb")
    private String submittedJson;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ResponseStatus status;

    /** Stamped at EACH submit; null until the first one. */
    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SubmittedResponse() {}

    /** A new response starts as a DRAFT. */
    public SubmittedResponse(UUID rfiId, UUID versionId, UUID vendorId, String draftJson, Instant now) {
        this.id = UUID.randomUUID();
        this.rfiId = rfiId;
        this.versionId = versionId;
        this.vendorId = vendorId;
        this.draftJson = draftJson;
        this.status = ResponseStatus.DRAFT;
        this.updatedAt = now;
    }

    /** Saves the draft. A SUBMITTED response stays SUBMITTED (staff keep the last submitted version); WITHDRAWN reopens as DRAFT. */
    public void saveDraft(String draftJson, Instant now) {
        this.draftJson = draftJson;
        if (status == ResponseStatus.WITHDRAWN) {
            status = ResponseStatus.DRAFT;
        }
        this.updatedAt = now;
    }

    /** Publishes the draft as the submitted version. */
    public void submit(Instant now) {
        this.submittedJson = draftJson;
        this.status = ResponseStatus.SUBMITTED;
        this.submittedAt = now;
        this.updatedAt = now;
    }

    public void withdraw(Instant now) {
        this.status = ResponseStatus.WITHDRAWN;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getRfiId() { return rfiId; }
    public UUID getVersionId() { return versionId; }
    public UUID getVendorId() { return vendorId; }
    public String getDraftJson() { return draftJson; }
    public String getSubmittedJson() { return submittedJson; }
    public ResponseStatus getStatus() { return status; }
    public Instant getSubmittedAt() { return submittedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
