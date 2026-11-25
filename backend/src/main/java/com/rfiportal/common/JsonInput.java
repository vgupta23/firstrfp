package com.rfiportal.common;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Strict parsing of client-supplied JSON: no trailing tokens, no duplicate keys, bounded size and depth, and no
 * U+0000 (which Postgres jsonb cannot store). Every failure is a 400.
 */
public final class JsonInput {

    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .build();

    private JsonInput() {}

    public static JsonNode parse(String raw, int maxBytes, String what) {
        if (raw == null) {
            throw bad(what + " is missing");
        }
        if (raw.length() > maxBytes || raw.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw bad(what + " exceeds " + (maxBytes % (1024 * 1024) == 0 ? (maxBytes / (1024 * 1024)) + " MB"
                    : maxBytes + " bytes"));
        }
        JsonNode node;
        try {
            node = STRICT.readTree(raw);
        } catch (StreamConstraintsException e) {
            throw bad(what + " is nested too deeply");
        } catch (Exception e) {
            throw bad(what + " is not valid JSON");
        }
        if (node == null || node.isMissingNode()) {
            throw bad(what + " is not valid JSON");
        }
        if (containsNul(node)) {
            throw bad(what + " contains a NUL character");
        }
        return node;
    }

    public static JsonNode parseObject(String raw, int maxBytes, String what) {
        JsonNode node = parse(raw, maxBytes, what);
        if (!node.isObject()) {
            throw bad(what + " must be a JSON object");
        }
        return node;
    }

    /** Iterative walk over string values and field names. */
    private static boolean containsNul(JsonNode root) {
        Deque<JsonNode> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            JsonNode n = stack.pop();
            if (n.isTextual()) {
                if (n.textValue().indexOf('\u0000') >= 0) {
                    return true;
                }
            } else if (n.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> it = n.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> e = it.next();
                    if (e.getKey().indexOf('\u0000') >= 0) {
                        return true;
                    }
                    stack.push(e.getValue());
                }
            } else if (n.isArray()) {
                n.forEach(stack::push);
            }
        }
        return false;
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
