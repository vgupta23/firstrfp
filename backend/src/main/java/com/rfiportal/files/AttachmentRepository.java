package com.rfiportal.files;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

    List<Attachment> findByOwnerTypeAndOwnerIdOrderByCreatedAtAsc(AttachmentOwner type, UUID ownerId);

    Optional<Attachment> findByIdAndOwnerTypeAndOwnerId(UUID id, AttachmentOwner type, UUID ownerId);

    long countByOwnerTypeAndOwnerId(AttachmentOwner type, UUID ownerId);

    long countByOwnerTypeAndOwnerIdAndUploadedBy(AttachmentOwner type, UUID ownerId, UUID uploadedBy);

    long countByIdInAndOwnerTypeAndOwnerIdAndUploadedBy(Collection<UUID> ids, AttachmentOwner type, UUID ownerId,
            UUID uploadedBy);

    @Query("select coalesce(sum(a.sizeBytes), 0) from Attachment a "
            + "where a.ownerType = :type and a.ownerId = :ownerId and a.uploadedBy = :uploadedBy")
    long sumSize(@Param("type") AttachmentOwner type, @Param("ownerId") UUID ownerId,
            @Param("uploadedBy") UUID uploadedBy);
}
