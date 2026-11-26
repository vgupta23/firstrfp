package com.rfiportal.qa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A vendor's question about an RFI. All text is plain text and must be rendered as text by clients. */
@Entity
@Table(name = "clarifications")
public class Clarification {

    @Id
    private UUID id;

    @Column(name = "rfi_id", nullable = false)
    private UUID rfiId;

    @Column(name = "asked_by_vendor_id", nullable = false)
    private UUID askedByVendorId;

    @Column(name = "question_text", nullable = false, columnDefinition = "text")
    private String questionText;

    @Column(name = "public_question_text", columnDefinition = "text")
    private String publicQuestionText;

    @Column(name = "answer_text", columnDefinition = "text")
    private String answerText;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ClarificationStatus status = ClarificationStatus.OPEN;

    @Column(name = "asked_at", nullable = false)
    private Instant askedAt;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "answered_by")
    private UUID answeredBy;

    @Column(name = "unpublished_at")
    private Instant unpublishedAt;

    @Column(name = "unpublished_by")
    private UUID unpublishedBy;

    protected Clarification() {}

    public Clarification(UUID rfiId, UUID askedByVendorId, String questionText, Instant askedAt) {
        this.id = UUID.randomUUID();
        this.rfiId = rfiId;
        this.askedByVendorId = askedByVendorId;
        this.questionText = questionText;
        this.askedAt = askedAt;
    }

    void publish(String publicQuestionText, String answerText, Instant at, UUID by) {
        this.publicQuestionText = publicQuestionText;
        this.answerText = answerText;
        this.answeredAt = at;
        this.answeredBy = by;
        this.unpublishedAt = null;
        this.unpublishedBy = null;
    }

    void unpublish(Instant at, UUID by) {
        this.unpublishedAt = at;
        this.unpublishedBy = by;
    }

    void changeStatus(ClarificationStatus status) { this.status = status; }

    public UUID getId() { return id; }
    public UUID getRfiId() { return rfiId; }
    public UUID getAskedByVendorId() { return askedByVendorId; }
    public String getQuestionText() { return questionText; }
    public String getPublicQuestionText() { return publicQuestionText; }
    public String getAnswerText() { return answerText; }
    public ClarificationStatus getStatus() { return status; }
    public Instant getAskedAt() { return askedAt; }
    public Instant getAnsweredAt() { return answeredAt; }
    public UUID getAnsweredBy() { return answeredBy; }
    public Instant getUnpublishedAt() { return unpublishedAt; }
    public UUID getUnpublishedBy() { return unpublishedBy; }
}
