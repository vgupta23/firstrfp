package com.rfiportal.rfi;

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

@Entity
@Table(name = "rfis")
public class Rfi {

    @Id
    private UUID id;

    @Column(name = "rfi_number", nullable = false, unique = true, length = 32)
    private String rfiNumber;

    @Column(nullable = false, length = 512)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private RfiStatus status = RfiStatus.DRAFT;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "survey_json", nullable = false, columnDefinition = "jsonb")
    private String surveyJson = "{}";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "close_at")
    private Instant closeAt;

    @Column(name = "last_return_comment", columnDefinition = "text")
    private String lastReturnComment;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected Rfi() {}

    public Rfi(String rfiNumber, String title, String description, UUID createdBy, Instant createdAt, Instant closeAt) {
        this.id = UUID.randomUUID();
        this.rfiNumber = rfiNumber;
        this.title = title;
        this.description = description;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.closeAt = closeAt;
    }

    void replaceSurvey(String surveyJson) { this.surveyJson = surveyJson; }
    void setLastReturnComment(String c) { this.lastReturnComment = c; }
    void setPublishedAt(Instant t) { this.publishedAt = t; }
    void setCloseAt(Instant t) { this.closeAt = t; }
    void setClosedAt(Instant t) { this.closedAt = t; }
    void changeStatus(RfiStatus status) { this.status = status; }

    public UUID getId() { return id; }
    public String getRfiNumber() { return rfiNumber; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public RfiStatus getStatus() { return status; }
    public UUID getCreatedBy() { return createdBy; }
    public String getSurveyJson() { return surveyJson; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCloseAt() { return closeAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public Instant getClosedAt() { return closedAt; }
    public String getLastReturnComment() { return lastReturnComment; }
}
