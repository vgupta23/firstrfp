package com.rfiportal.vendor;

import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/vendor-registration")
public class VendorRegistrationController {

    private static final Map<String, String> ACCEPTED = Map.of("message",
            "Thank you. If the details can be registered, an email with a link to verify your address and set a password is on its way.");

    private final VendorRegistrationService service;

    public VendorRegistrationController(VendorRegistrationService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<Map<String, String>> register(@Valid @RequestBody VendorRegistrationRequest request) {
        service.register(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ACCEPTED);
    }

    @ExceptionHandler(RegistrationUnavailableException.class)
    ResponseEntity<Map<String, String>> unavailable(RegistrationUnavailableException e) {
        org.slf4j.LoggerFactory.getLogger(getClass()).error("Vendor registration unavailable", e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "Registration is temporarily unavailable. Please try again later."));
    }
}
