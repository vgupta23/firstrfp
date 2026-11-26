package com.rfiportal.files;

import com.rfiportal.files.AttachmentDtos.AttachmentResponse;
import com.rfiportal.files.AttachmentDtos.UploadedFile;
import com.rfiportal.security.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class AttachmentController {

    private final AttachmentService service;

    public AttachmentController(AttachmentService service) {
        this.service = service;
    }

    @PostMapping(value = "/api/rfis/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE')")
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentResponse upload(CurrentUser me, @PathVariable UUID id, @RequestParam("file") MultipartFile file) {
        return service.uploadToRfi(me, id, file);
    }

    @DeleteMapping("/api/rfis/{id}/attachments/{attId}")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(CurrentUser me, @PathVariable UUID id, @PathVariable UUID attId) {
        service.deleteFromRfi(me, id, attId);
    }

    @GetMapping("/api/rfis/{id}/attachments")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE','VENDOR_ROLE')")
    public List<AttachmentResponse> list(CurrentUser me, @PathVariable UUID id) {
        return service.listForRfi(me, id);
    }

    @GetMapping("/api/attachments/{id}")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE','VENDOR_ROLE')")
    public ResponseEntity<InputStreamResource> download(CurrentUser me, @PathVariable UUID id) {
        AttachmentService.Download d = service.download(me, id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(d.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(d.contentType()))
                .contentLength(d.size())
                .body(new InputStreamResource(d.stream()));
    }

    @PostMapping(value = "/api/addenda/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('SME_ROLE')")
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentResponse uploadToAddendum(CurrentUser me, @PathVariable UUID id,
            @RequestParam("file") MultipartFile file) {
        return service.uploadToAddendum(me, id, file);
    }

    @DeleteMapping("/api/addenda/{id}/attachments/{attId}")
    @PreAuthorize("hasRole('SME_ROLE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFromAddendum(CurrentUser me, @PathVariable UUID id, @PathVariable UUID attId) {
        service.deleteFromAddendum(me, id, attId);
    }

    @PostMapping(value = "/api/vendor/rfis/{id}/response/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    @ResponseStatus(HttpStatus.CREATED)
    public UploadedFile uploadResponseFile(CurrentUser me, @PathVariable UUID id,
            @RequestParam("file") MultipartFile file) {
        return service.uploadResponseFile(me, id, file);
    }

    @DeleteMapping("/api/vendor/rfis/{id}/response/attachments/{fileId}")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteResponseFile(CurrentUser me, @PathVariable UUID id, @PathVariable UUID fileId) {
        service.deleteResponseFile(me, id, fileId);
    }
}
