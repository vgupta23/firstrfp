package com.rfiportal.response;

import com.rfiportal.response.ResponseDtos.OwnResponse;
import com.rfiportal.response.ResponseDtos.OwnResponseDetail;
import com.rfiportal.response.ResponseDtos.ResponseSummary;
import com.rfiportal.response.ResponseDtos.SaveRequest;
import com.rfiportal.response.ResponseDtos.SubmitRequest;
import com.rfiportal.response.ResponseDtos.StaffResponse;
import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ResponseController {

    private final ResponseService service;
    private final ResponseExportService exports;

    public ResponseController(ResponseService service, ResponseExportService exports) {
        this.service = service;
        this.exports = exports;
    }

    @PutMapping("/api/vendor/rfis/{id}/response")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public OwnResponse save(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody SaveRequest body) {
        return service.saveDraft(me, id, body.answersJson());
    }

    /** Body is optional: when present its answersJson is saved as the draft first. */
    @PostMapping("/api/vendor/rfis/{id}/response/submit")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public OwnResponse submit(CurrentUser me, @PathVariable UUID id,
            @RequestBody(required = false) SubmitRequest body) {
        return service.submit(me, id, body == null ? null : body.answersJson());
    }

    @PostMapping("/api/vendor/rfis/{id}/response/withdraw")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public OwnResponse withdraw(CurrentUser me, @PathVariable UUID id) {
        return service.withdraw(me, id);
    }

    @GetMapping("/api/vendor/rfis/{id}/response")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public OwnResponse getOwn(CurrentUser me, @PathVariable UUID id) {
        return service.getOwn(me, id);
    }

    @GetMapping("/api/vendor/responses")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public List<ResponseSummary> listOwn(CurrentUser me) {
        return service.listOwn(me);
    }

    @GetMapping("/api/vendor/responses/{rfiId}")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public OwnResponseDetail getOwnDetail(CurrentUser me, @PathVariable UUID rfiId) {
        return service.getOwnDetail(me, rfiId);
    }

    @GetMapping("/api/rfis/{id}/responses")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public List<StaffResponse> listForRfi(@PathVariable UUID id) {
        return service.listForStaff(id);
    }

    /** CSV or Excel export of the SUBMITTED responses; the temp file is deleted when the stream is closed. */
    @GetMapping("/api/rfis/{id}/responses/export")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public ResponseEntity<InputStreamResource> export(CurrentUser me, @PathVariable UUID id,
            @RequestParam(required = false) String format) throws IOException {
        ResponseExportService.Export e = exports.export(me, id, format);
        try {
            long size = Files.size(e.file());
            java.io.InputStream in = Files.newInputStream(e.file(), StandardOpenOption.DELETE_ON_CLOSE);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment().filename(e.filename()).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.parseMediaType(e.contentType()))
                    .contentLength(size)
                    .body(new InputStreamResource(in));
        } catch (IOException | RuntimeException ex) {
            Files.deleteIfExists(e.file()); // never leave the export on disk when the body cannot be started
            throw ex;
        }
    }
}
