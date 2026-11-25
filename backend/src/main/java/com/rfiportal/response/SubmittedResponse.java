package com.rfiportal.response;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "answers", nullable = false, columnDefinition = "jsonb")
    private String answersJson;

    /** Column is NOT NULL with a DRAFT default; Task 19 replaces this with a real draft/submitted lifecycle. */
    @Column(nullable = false, insertable = true, updatable = false)
    private String status = "SUBMITTED";

    @Column(name = "submitted_at", updatable = false)
    private Instant submittedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SubmittedResponse() {}

    public SubmittedResponse(UUID rfiId, UUID versionId, UUID vendorId, String answersJson, Instant now) {
        this.id = UUID.randomUUID();
        this.rfiId = rfiId;
        this.versionId = versionId;
        this.vendorId = vendorId;
        this.answersJson = answersJson;
        this.submittedAt = now;
        this.updatedAt = now;
    }

    public void update(String answersJson, Instant now) {
        this.answersJson = answersJson;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getRfiId() { return rfiId; }
    public UUID getVersionId() { return versionId; }
    public UUID getVendorId() { return vendorId; }
    public String getAnswersJson() { return answersJson; }
    public Instant getSubmittedAt() { return submittedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
