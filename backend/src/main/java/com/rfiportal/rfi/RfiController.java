package com.rfiportal.rfi;

import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/rfis")
public class RfiController {

    public record CreateRfiRequest(
            @NotBlank @Size(max = 512) String title,
            @Size(max = 10000) String description,
            Instant closeAt) {}

    private final RfiService service;

    public RfiController(RfiService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('SME_ROLE')")
    public Rfi create(CurrentUser me, @Valid @RequestBody CreateRfiRequest req) {
        return service.create(me, req.title(), req.description(), req.closeAt());
    }
}
