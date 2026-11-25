package com.rfiportal.vendor;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM (random 12-byte IV prepended, base64) for the tax ID at rest, plus a deterministic HMAC-SHA256 hash
 * (key derived from the same secret) so duplicates can be detected without decrypting.
 */
@Component
@Converter
public class TaxIdConverter implements AttributeConverter<String, String> {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec aesKey;
    private final SecretKeySpec hmacKey;
    private final SecureRandom random = new SecureRandom();

    public TaxIdConverter(@Value("${rfi.crypto.key:}") String base64Key) {
        String hint = "rfi.crypto.key must be a base64-encoded 32-byte key (env RFI_CRYPTO_KEY); "
                + "for local development run with the 'dev' Spring profile";
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalArgumentException(hint);
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(hint, e);
        }
        if (key.length != 32) {
            throw new IllegalArgumentException(hint);
        }
        this.aesKey = new SecretKeySpec(key, "AES");
        this.hmacKey = new SecretKeySpec(hmac(key, "rfi-tax-id-hash-v1".getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
    }

    @Override
    public String convertToDatabaseColumn(String plain) {
        if (plain == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Tax ID encryption failed", e);
        }
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        if (stored == null) {
            return null;
        }
        try {
            byte[] raw = Base64.getDecoder().decode(stored);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES));
            return new String(c.doFinal(raw, IV_BYTES, raw.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Tax ID decryption failed", e);
        }
    }

    /** Keyed, deterministic hash of the normalised tax ID (letters/digits only, upper case). */
    public String hash(String taxId) {
        return HexFormat.of().formatHex(hmac(hmacKey, normalise(taxId).getBytes(StandardCharsets.UTF_8)));
    }

    public static String normalise(String taxId) {
        return taxId.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        return hmac(new SecretKeySpec(key, "HmacSHA256"), data);
    }

    private static byte[] hmac(SecretKeySpec key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
