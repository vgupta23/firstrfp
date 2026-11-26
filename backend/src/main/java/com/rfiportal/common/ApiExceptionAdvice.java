package com.rfiportal.common;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Turns the exceptions below into the portal's JSON error body ({status, error, message, path}) with a curated
 * message: a ResponseStatusException's reason, the multipart size cap, and the NUL-character rejection of an
 * unreadable body (any other unreadable body gets an empty message). Every other exception keeps Spring Boot's
 * default error body, which carries no message. Reasons thrown in this code base are fixed texts (no tax IDs,
 * emails or tokens), so they are safe to return.
 */
@RestControllerAdvice
public class ApiExceptionAdvice {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, Object>> handle(ResponseStatusException e, HttpServletRequest request) {
        HttpStatusCode code = e.getStatusCode();
        HttpStatus known = HttpStatus.resolve(code.value());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", code.value());
        body.put("error", known == null ? "Error" : known.getReasonPhrase());
        body.put("message", e.getReason() == null ? "" : e.getReason());
        body.put("path", request.getRequestURI());
        return ResponseEntity.status(code).headers(e.getHeaders()).body(body);
    }

    /** The multipart parser's own cap (25 MB per file at most); reported like every other file-size rejection. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> tooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        return handle(new ResponseStatusException(HttpStatus.BAD_REQUEST, "The file exceeds the maximum upload size"), request);
    }

    /**
     * Only the NUL rejection gets a curated message; every other unreadable body keeps the plain 400 with no detail
     * (Jackson's own messages can echo input and internals).
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> unreadable(HttpMessageNotReadableException e, HttpServletRequest request) {
        boolean nul = false;
        for (Throwable t = e; t != null && !nul; t = t.getCause() == t ? null : t.getCause()) {
            nul = t instanceof NulCharacterException;
        }
        return handle(new ResponseStatusException(HttpStatus.BAD_REQUEST, nul ? NulCharacterException.MESSAGE : null),
                request);
    }
}
