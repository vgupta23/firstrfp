package com.rfiportal.rfi;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A plain-text amendment to a published RFI. Title and body are never interpreted as markup. */
@Entity
@Table(name = "addenda")
public class Addendum {

    @Id
    private UUID id;

    @Column(name = "rfi_id", nullable = false)
    private UUID rfiId;

    @Column(nullable = false)
    private int number;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Column(name = "new_close_at")
    private Instant newCloseAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AddendumStatus status = AddendumStatus.DRAFT;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "return_comment", columnDefinition = "text")
    private String returnComment;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "published_by")
    private UUID publishedBy;

    protected Addendum() {}

    public Addendum(UUID rfiId, int number, String title, String body, Instant newCloseAt, UUID createdBy,
            Instant createdAt) {
        this.id = UUID.randomUUID();
        this.rfiId = rfiId;
        this.number = number;
        this.title = title;
        this.body = body;
        this.newCloseAt = newCloseAt;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    void edit(String title, String body, Instant newCloseAt) {
        this.title = title;
        this.body = body;
        this.newCloseAt = newCloseAt;
    }

    void changeStatus(AddendumStatus status) { this.status = status; }
    void setReturnComment(String c) { this.returnComment = c; }
    void setSubmittedAt(Instant t) { this.submittedAt = t; }

    void markPublished(Instant at, UUID by) {
        this.publishedAt = at;
        this.publishedBy = by;
    }

    public UUID getId() { return id; }
    public UUID getRfiId() { return rfiId; }
    public int getNumber() { return number; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public Instant getNewCloseAt() { return newCloseAt; }
    public AddendumStatus getStatus() { return status; }
    public UUID getCreatedBy() { return createdBy; }
    public String getReturnComment() { return returnComment; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSubmittedAt() { return submittedAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public UUID getPublishedBy() { return publishedBy; }
}
