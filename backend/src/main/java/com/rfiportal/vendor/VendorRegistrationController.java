package com.rfiportal.vendor;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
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
        service.submit(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ACCEPTED);
    }

    /** Handled here so Spring never logs the rejected values (tax ID) of an invalid request. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, Object>> invalid(MethodArgumentNotValidException e) {
        List<String> fields = Stream.concat(
                        e.getBindingResult().getFieldErrors().stream().map(FieldError::getField),
                        e.getBindingResult().getGlobalErrors().stream().map(ObjectError::getCode))
                .distinct().toList();
        return ResponseEntity.badRequest().body(Map.of("error", "validation_failed", "fields", fields));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "malformed_request"));
    }

    @ExceptionHandler(RegistrationUnavailableException.class)
    ResponseEntity<Map<String, String>> unavailable(RegistrationUnavailableException e) {
        org.slf4j.LoggerFactory.getLogger(getClass()).error("Vendor registration unavailable", e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "Registration is temporarily unavailable. Please try again later."));
    }
}
