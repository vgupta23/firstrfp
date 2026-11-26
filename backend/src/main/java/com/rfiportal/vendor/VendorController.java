package com.rfiportal.vendor;

import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.VendorDtos.DecisionRequest;
import com.rfiportal.vendor.VendorDtos.DocumentResponse;
import com.rfiportal.vendor.VendorDtos.QualifyRequest;
import com.rfiportal.vendor.VendorDtos.ProfileUpdate;
import com.rfiportal.vendor.VendorDtos.VendorResponse;
import com.rfiportal.vendor.VendorDtos.VendorSummary;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.InputStreamResource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class VendorController {

    private final VendorService service;

    public VendorController(VendorService service) {
        this.service = service;
    }

    @GetMapping("/api/vendor/profile")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public VendorResponse profile(CurrentUser me) {
        return service.profile(me);
    }

    @PutMapping("/api/vendor/profile")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public VendorResponse updateProfile(CurrentUser me, @Valid @RequestBody ProfileUpdate body) {
        return service.updateProfile(me, body);
    }

    @PostMapping(value = "/api/vendor/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentResponse upload(CurrentUser me, @RequestParam("type") DocumentType type,
            @RequestParam("file") MultipartFile file) {
        return service.uploadDocument(me, type, file);
    }

    @GetMapping("/api/vendor/documents/{docId}")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public ResponseEntity<InputStreamResource> downloadOwn(CurrentUser me, @PathVariable UUID docId) {
        return stream(service.downloadOwn(me, docId));
    }

    @GetMapping("/api/vendors")
    @PreAuthorize("hasAnyRole('LEGAL_ROLE','ADMIN_ROLE')")
    public List<VendorSummary> list(@RequestParam(required = false) VendorStatus status) {
        return service.list(status);
    }

    @GetMapping("/api/vendors/{id}")
    @PreAuthorize("hasAnyRole('LEGAL_ROLE','ADMIN_ROLE')")
    public VendorResponse detail(@PathVariable UUID id) {
        return service.detail(id);
    }

    @GetMapping("/api/vendors/{id}/documents/{docId}")
    @PreAuthorize("hasAnyRole('LEGAL_ROLE','ADMIN_ROLE')")
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID id, @PathVariable UUID docId) {
        return stream(service.downloadForStaff(id, docId));
    }

    @PostMapping("/api/vendors/{id}/qualify")
    @PreAuthorize("hasRole('LEGAL_ROLE')")
    public VendorResponse qualify(CurrentUser me, @PathVariable UUID id,
            @Valid @RequestBody(required = false) QualifyRequest body) {
        return service.qualify(me, id, body == null ? null : body.note(),
                Optional.ofNullable(body == null ? null : body.qualifiedUntil()));
    }

    @PostMapping("/api/vendors/{id}/reject")
    @PreAuthorize("hasRole('LEGAL_ROLE')")
    public VendorResponse reject(CurrentUser me, @PathVariable UUID id,
            @Valid @RequestBody(required = false) DecisionRequest body) {
        return service.reject(me, id, body == null ? null : body.note());
    }

    @PostMapping("/api/vendors/{id}/prevet")
    @PreAuthorize("hasAnyRole('LEGAL_ROLE','ADMIN_ROLE')")
    public VendorResponse prevet(CurrentUser me, @PathVariable UUID id,
            @Valid @RequestBody(required = false) QualifyRequest body) {
        return service.markPreVetted(me, id, Optional.ofNullable(body == null ? null : body.qualifiedUntil()));
    }

    private static ResponseEntity<InputStreamResource> stream(VendorService.Download d) {
        ResponseEntity.BodyBuilder b = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(d.fileName(), java.nio.charset.StandardCharsets.UTF_8)
                                .build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(d.contentType()));
        if (d.size() >= 0) {
            b.contentLength(d.size());
        }
        return b.body(new InputStreamResource(d.stream()));
    }
}
