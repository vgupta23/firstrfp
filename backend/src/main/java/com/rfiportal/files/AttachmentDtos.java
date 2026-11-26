package com.rfiportal.files;

import java.time.Instant;
import java.util.UUID;

public final class AttachmentDtos {

    private AttachmentDtos() {}

    public record AttachmentResponse(UUID id, String name, long size, String contentType, Instant createdAt) {
        public static AttachmentResponse from(Attachment a) {
            return new AttachmentResponse(a.getId(), a.getOriginalName(), a.getSizeBytes(), a.getContentType(),
                    a.getCreatedAt());
        }
    }

    /** What SurveyJS needs for a file answer; the id is referenced as "attachment:&lt;fileId&gt;". */
    public record UploadedFile(UUID fileId, String name, long size, String contentType) {}
}
