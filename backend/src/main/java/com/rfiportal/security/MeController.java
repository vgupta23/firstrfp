package com.rfiportal.security;

import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MeController {

    public record MeResponse(UUID userId, String email, Set<String> roles) {}

    @GetMapping("/api/me")
    MeResponse me(CurrentUser me) {
        return new MeResponse(me.userId(), me.email(), me.roles());
    }
}
