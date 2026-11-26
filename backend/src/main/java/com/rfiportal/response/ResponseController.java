package com.rfiportal.response;

import com.rfiportal.response.ResponseDtos.OwnResponse;
import com.rfiportal.response.ResponseDtos.OwnResponseDetail;
import com.rfiportal.response.ResponseDtos.ResponseSummary;
import com.rfiportal.response.ResponseDtos.SaveRequest;
import com.rfiportal.response.ResponseDtos.SubmitRequest;
import com.rfiportal.response.ResponseDtos.StaffResponse;
import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ResponseController {

    private final ResponseService service;

    public ResponseController(ResponseService service) {
        this.service = service;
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
}
