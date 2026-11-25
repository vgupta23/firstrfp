package com.rfiportal.admin;

import com.rfiportal.keycloak.KeycloakUserSummary;
import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN_ROLE')")
public class AdminUserController {

    public record CreateUserRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @NotBlank @Size(max = 64) String role) {}

    public record RolesRequest(@NotNull @Size(max = 3) Set<@NotBlank @Size(max = 64) String> roles) {}

    public record EnabledRequest(@NotNull Boolean enabled) {}

    static final String UUID_RE = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

    private final AdminUserService service;

    public AdminUserController(AdminUserService service) {
        this.service = service;
    }

    @GetMapping
    public List<KeycloakUserSummary> list(@RequestParam(defaultValue = "0") int first,
            @RequestParam(defaultValue = "50") int max) {
        return service.list(first, max);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public KeycloakUserSummary create(CurrentUser me, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateUserRequest req) {
        return service.create(me, jwt.getSubject(), req.email(), req.firstName(), req.lastName(), req.role());
    }

    @PutMapping("/{id}/roles")
    public KeycloakUserSummary setRoles(CurrentUser me, @AuthenticationPrincipal Jwt jwt, @PathVariable @Pattern(regexp = UUID_RE) String id,
            @Valid @RequestBody RolesRequest req) {
        return service.setRoles(me, jwt.getSubject(), id, req.roles());
    }

    @PutMapping("/{id}/enabled")
    public KeycloakUserSummary setEnabled(CurrentUser me, @AuthenticationPrincipal Jwt jwt, @PathVariable @Pattern(regexp = UUID_RE) String id,
            @Valid @RequestBody EnabledRequest req) {
        return service.setEnabled(me, jwt.getSubject(), id, req.enabled());
    }
}
