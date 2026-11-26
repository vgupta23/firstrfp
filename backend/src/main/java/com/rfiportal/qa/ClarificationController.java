package com.rfiportal.qa;

import com.rfiportal.qa.ClarificationService.OwnItem;
import com.rfiportal.qa.ClarificationService.StaffClarification;
import com.rfiportal.qa.ClarificationService.VendorClarifications;
import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ClarificationController {

    /** Plain text only: stored as given, clients must render it as text. */
    public record AskRequest(@NotBlank @Size(max = 2000) String question) {}

    public record AnswerRequest(@NotBlank @Size(max = 2000) String publicQuestionText,
            @NotBlank @Size(max = 10000) String answerText) {}

    public record UnpublishRequest(@NotBlank @Size(max = 1000) String reason) {}

    private final ClarificationService service;

    public ClarificationController(ClarificationService service) {
        this.service = service;
    }

    @PostMapping("/api/vendor/rfis/{id}/clarifications")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    @ResponseStatus(HttpStatus.CREATED)
    public OwnItem ask(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody AskRequest req) {
        return service.ask(me, id, req.question());
    }

    @GetMapping("/api/vendor/rfis/{id}/clarifications")
    @PreAuthorize("hasRole('VENDOR_ROLE')")
    public VendorClarifications vendorList(CurrentUser me, @PathVariable UUID id) {
        return service.listForVendor(me, id);
    }

    @GetMapping("/api/rfis/{id}/clarifications")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public List<StaffClarification> staffList(@PathVariable UUID id) {
        return service.listForStaff(id);
    }

    @PostMapping("/api/clarifications/{id}/answer")
    @PreAuthorize("hasRole('SME_ROLE')")
    public StaffClarification answer(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody AnswerRequest req) {
        return service.answer(me, id, req.publicQuestionText(), req.answerText());
    }

    @PostMapping("/api/clarifications/{id}/unpublish")
    @PreAuthorize("hasRole('LEGAL_ROLE')")
    public StaffClarification unpublish(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody UnpublishRequest req) {
        return service.unpublish(me, id, req.reason());
    }
}
