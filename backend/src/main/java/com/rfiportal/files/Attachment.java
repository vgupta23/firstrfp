package com.rfiportal.files;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A stored file. For RFI and ADDENDUM the owner is that entity's id; for RESPONSE the owner is the RFI id (the
 * response row may not exist yet when a vendor uploads) and the owning vendor is the uploader.
 */
@Entity
@Table(name = "attachments")
public class Attachment {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "owner_type", nullable = false, length = 16)
    private AttachmentOwner ownerType;

    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;

    @Column(name = "original_name", nullable = false)
    private String originalName;

    @Column(name = "storage_path", nullable = false, length = 512)
    private String storagePath;

    @Column(name = "content_type", nullable = false, length = 128)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "uploaded_by", nullable = false)
    private UUID uploadedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Attachment() {}

    public Attachment(AttachmentOwner ownerType, UUID ownerId, String originalName, String storagePath,
            String contentType, long sizeBytes, UUID uploadedBy, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.ownerType = ownerType;
        this.ownerId = ownerId;
        this.originalName = originalName;
        this.storagePath = storagePath;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.uploadedBy = uploadedBy;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public AttachmentOwner getOwnerType() { return ownerType; }
    public UUID getOwnerId() { return ownerId; }
    public String getOriginalName() { return originalName; }
    public String getStoragePath() { return storagePath; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public UUID getUploadedBy() { return uploadedBy; }
    public Instant getCreatedAt() { return createdAt; }
}
