package com.rfiportal.common;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonMappingException;

/** A request body string (value or key) contained U+0000, which Postgres text and jsonb cannot store. */
public class NulCharacterException extends JsonMappingException {

    public static final String MESSAGE = "Text must not contain NUL characters";

    public NulCharacterException(JsonParser p) {
        super(p, MESSAGE);
    }
}
