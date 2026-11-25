package com.rfiportal.vendor;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Upload checks: declared content type, extension and magic bytes must all agree (PDF, PNG, JPEG only). */
final class DocumentValidator {

    private static final Map<String, String> EXTENSION_TYPES =
            Map.of("pdf", "application/pdf", "png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg");

    private DocumentValidator() {}

    /** Returns the canonical content type to store, or throws 400. */
    static String validate(MultipartFile file, long maxBytes) {
        if (file == null || file.isEmpty()) {
            throw bad("A non-empty file is required");
        }
        if (file.getSize() > maxBytes) {
            throw bad("File exceeds the " + (maxBytes / (1024 * 1024)) + " MB limit");
        }
        String name = sanitizeName(file.getOriginalFilename());
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        String byExtension = EXTENSION_TYPES.get(ext);
        if (byExtension == null) {
            throw bad("Only PDF, PNG and JPG files are accepted");
        }
        String declared = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT).strip();
        int semi = declared.indexOf(';');
        if (semi >= 0) {
            declared = declared.substring(0, semi).strip();
        }
        if ("image/jpg".equals(declared)) {
            declared = "image/jpeg";
        }
        if (!byExtension.equals(declared)) {
            throw bad("Content type does not match the file extension");
        }
        if (!byExtension.equals(sniff(file))) {
            throw bad("File content does not match its type");
        }
        return byExtension;
    }

    private static String sniff(MultipartFile file) {
        byte[] head = new byte[8];
        int n;
        try (InputStream in = file.getInputStream()) {
            n = in.readNBytes(head, 0, head.length);
        } catch (IOException e) {
            throw bad("Could not read the file");
        }
        byte[] h = Arrays.copyOf(head, n);
        if (startsWith(h, "%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
            return "application/pdf";
        }
        if (startsWith(h, new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})) {
            return "image/png";
        }
        if (startsWith(h, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            return "image/jpeg";
        }
        return null;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        return data.length >= prefix.length && Arrays.equals(Arrays.copyOf(data, prefix.length), prefix);
    }

    /** Strips directories and control characters and caps the length; for metadata only, never for a path. */
    static String sanitizeName(String original) {
        String n = original == null ? "" : original;
        n = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1);
        n = n.replaceAll("[\\p{Cntrl}\"]", "").strip();
        if (n.length() > 255) {
            int dot = n.lastIndexOf('.');
            String ext = dot >= 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            n = n.substring(0, 255 - ext.length()) + ext;
        }
        return n.isBlank() ? "document" : n;
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
