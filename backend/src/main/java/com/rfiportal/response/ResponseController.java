package com.rfiportal.response;

import com.rfiportal.response.ResponseDtos.OwnResponse;
import com.rfiportal.response.ResponseDtos.OwnResponseDetail;
import com.rfiportal.response.ResponseDtos.ResponseSummary;
import com.rfiportal.response.ResponseDtos.SaveRequest;
import com.rfiportal.response.ResponseDtos.StaffResponse;
import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
        return service.submitOrUpdate(me, id, body.answersJson());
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
