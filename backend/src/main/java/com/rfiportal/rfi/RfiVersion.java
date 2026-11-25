package com.rfiportal.rfi;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Immutable snapshot of the survey taken at legal approval. */
@Entity
@Table(name = "rfi_versions")
public class RfiVersion {

    @Id
    private UUID id;

    @Column(name = "rfi_id", nullable = false, updatable = false)
    private UUID rfiId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "survey_json", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String surveyJson;

    @Column(name = "approved_by", nullable = false, updatable = false)
    private UUID approvedBy;

    @Column(name = "approved_at", nullable = false, updatable = false)
    private Instant approvedAt;

    protected RfiVersion() {}

    public RfiVersion(UUID rfiId, int versionNo, String surveyJson, UUID approvedBy, Instant approvedAt) {
        this.id = UUID.randomUUID();
        this.rfiId = rfiId;
        this.versionNo = versionNo;
        this.surveyJson = surveyJson;
        this.approvedBy = approvedBy;
        this.approvedAt = approvedAt;
    }

    public UUID getId() { return id; }
    public UUID getRfiId() { return rfiId; }
    public int getVersionNo() { return versionNo; }
    public String getSurveyJson() { return surveyJson; }
    public UUID getApprovedBy() { return approvedBy; }
    public Instant getApprovedAt() { return approvedAt; }
}
