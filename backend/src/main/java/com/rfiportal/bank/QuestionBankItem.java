package com.rfiportal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "question_bank")
public class QuestionBankItem {

    @Id
    private UUID id;

    @Column(length = 128)
    private String category;

    @Column(nullable = false, length = 512)
    private String title;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private List<String> tags = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "question_json", nullable = false, columnDefinition = "jsonb")
    private String questionJson;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected QuestionBankItem() {}

    public QuestionBankItem(String category, List<String> tags, String title, String questionJson, UUID createdBy, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        update(category, tags, title, questionJson);
    }

    public void update(String category, List<String> tags, String title, String questionJson) {
        this.category = category;
        this.tags = new ArrayList<>(tags);
        this.title = title;
        this.questionJson = questionJson;
    }

    public void deactivate() { this.active = false; }

    public UUID getId() { return id; }
    public String getCategory() { return category; }
    public String getTitle() { return title; }
    public List<String> getTags() { return tags; }
    public String getQuestionJson() { return questionJson; }
    public boolean isActive() { return active; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
