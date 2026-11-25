package com.rfiportal.common;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Strict parsing of client-supplied JSON: no trailing tokens, no duplicate keys, bounded size and depth. */
public final class JsonInput {

    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .build();

    private JsonInput() {}

    /** Parses any JSON value; 400 if missing, over maxBytes, malformed, trailing content, duplicate keys or too deep. */
    public static JsonNode parse(String raw, int maxBytes, String what) {
        if (raw == null || raw.length() > maxBytes || raw.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw bad(what + " is missing or exceeds " + (maxBytes / (1024 * 1024)) + " MB");
        }
        try {
            JsonNode node = STRICT.readTree(raw);
            if (node == null || node.isMissingNode()) {
                throw bad(what + " is not valid JSON");
            }
            return node;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw bad(what + " is not valid JSON");
        }
    }

    public static JsonNode parseObject(String raw, int maxBytes, String what) {
        JsonNode node = parse(raw, maxBytes, what);
        if (!node.isObject()) {
            throw bad(what + " must be a JSON object");
        }
        return node;
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
