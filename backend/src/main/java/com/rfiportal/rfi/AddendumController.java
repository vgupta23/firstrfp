package com.rfiportal.rfi;

import com.rfiportal.rfi.AddendumService.AddendumResponse;
import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AddendumController {

    /** Plain text only: the server stores it as given and clients must render it as text. */
    public record AddendumRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 20000) String body,
            Instant newCloseAt) {}

    public record ReturnRequest(@Size(max = 4000) String comment) {}

    private final AddendumService service;

    public AddendumController(AddendumService service) {
        this.service = service;
    }

    @PostMapping("/api/rfis/{id}/addenda")
    @PreAuthorize("hasRole('SME_ROLE')")
    @ResponseStatus(HttpStatus.CREATED)
    public AddendumResponse create(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody AddendumRequest req) {
        return service.create(me, id, req.title(), req.body(), req.newCloseAt());
    }

    @GetMapping("/api/rfis/{id}/addenda")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE','VENDOR_ROLE')")
    public List<?> list(CurrentUser me, @PathVariable UUID id) {
        return service.list(me, id);
    }

    @PutMapping("/api/addenda/{id}")
    @PreAuthorize("hasRole('SME_ROLE')")
    public AddendumResponse update(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody AddendumRequest req) {
        return service.update(me, id, req.title(), req.body(), req.newCloseAt());
    }

    @PostMapping("/api/addenda/{id}/submit")
    @PreAuthorize("hasRole('SME_ROLE')")
    public AddendumResponse submit(CurrentUser me, @PathVariable UUID id) {
        return service.submit(me, id);
    }

    @PostMapping("/api/addenda/{id}/approve")
    @PreAuthorize("hasRole('LEGAL_ROLE')")
    public AddendumResponse approve(CurrentUser me, @PathVariable UUID id) {
        return service.approve(me, id);
    }

    @PostMapping("/api/addenda/{id}/return")
    @PreAuthorize("hasRole('LEGAL_ROLE')")
    public AddendumResponse returnToDraft(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody ReturnRequest req) {
        return service.returnToDraft(me, id, req.comment());
    }

    @DeleteMapping("/api/addenda/{id}")
    @PreAuthorize("hasRole('SME_ROLE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(CurrentUser me, @PathVariable UUID id) {
        service.delete(me, id);
    }
}
