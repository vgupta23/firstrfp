package com.rfiportal.common;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.KeyDeserializer;
import com.fasterxml.jackson.databind.deser.std.StringDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import java.io.IOException;
import org.springframework.stereotype.Component;

/**
 * Rejects every JSON string value and object key containing U+0000 while deserialising. Postgres text/jsonb refuse
 * that character, so without this any text field of any request body is a 500 waiting to happen. The failure
 * surfaces as an HttpMessageNotReadableException caused by NulCharacterException, which ApiExceptionAdvice maps to a
 * curated 400. (Request DTOs use String fields only; free-form JsonNode/Map bodies would need their own check.)
 */
@Component
public class NulRejectingModule extends SimpleModule {

    public NulRejectingModule() {
        super("NulRejectingModule");
        addDeserializer(String.class, new NulRejectingStringDeserializer());
        addKeyDeserializer(String.class, new NulRejectingKeyDeserializer());
    }

    static final class NulRejectingStringDeserializer extends StringDeserializer {
        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            return check(p, super.deserialize(p, ctxt));
        }
    }

    static final class NulRejectingKeyDeserializer extends KeyDeserializer {
        @Override
        public Object deserializeKey(String key, DeserializationContext ctxt) throws IOException {
            if (key != null && key.indexOf('\0') >= 0) {
                throw new NulCharacterException(ctxt.getParser());
            }
            return key;
        }
    }

    private static String check(JsonParser p, String value) throws IOException {
        if (value != null && value.indexOf('\0') >= 0) {
            throw new NulCharacterException(p);
        }
        return value;
    }
}
