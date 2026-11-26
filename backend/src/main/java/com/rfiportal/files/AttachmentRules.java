package com.rfiportal.files;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Attachment checks: extension, declared content type and content signature must agree; OOXML must be a sane zip. */
public final class AttachmentRules {

    public static final long MAX_BYTES = 25L * 1024 * 1024;
    static final int MAX_ZIP_ENTRIES = 10_000;
    static final long MAX_ZIP_UNCOMPRESSED = 200L * 1024 * 1024;

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final Map<String, String> EXTENSION_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"), Map.entry("doc", "application/msword"), Map.entry("docx", DOCX),
            Map.entry("xls", "application/vnd.ms-excel"), Map.entry("xlsx", XLSX), Map.entry("csv", "text/csv"),
            Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"));
    /** Extra declared types browsers really send for a given canonical type. */
    private static final Map<String, Set<String>> ALSO_ACCEPTED = Map.of(
            "text/csv", Set.of("application/csv", "application/vnd.ms-excel"),
            "image/jpeg", Set.of("image/jpg"));
    private static final byte[] OLE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A,
            (byte) 0xE1};
    private static final byte[] ZIP = {'P', 'K', 3, 4};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    private AttachmentRules() {}

    /** The sanitised name and canonical content type to store. */
    public record Checked(String name, String contentType) {}

    public static Checked validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw bad("A non-empty file is required");
        }
        if (file.getSize() > MAX_BYTES) {
            throw bad("File exceeds the 25 MB limit");
        }
        String name = FileNames.sanitize(file.getOriginalFilename());
        String ext = FileNames.extension(name);
        String canonical = EXTENSION_TYPES.get(ext);
        if (canonical == null) {
            throw bad("Only PDF, DOC, DOCX, XLS, XLSX, CSV, PNG and JPG files are accepted");
        }
        String declared = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT).strip();
        int semi = declared.indexOf(';');
        if (semi >= 0) {
            declared = declared.substring(0, semi).strip();
        }
        if (!canonical.equals(declared) && !ALSO_ACCEPTED.getOrDefault(canonical, Set.of()).contains(declared)) {
            throw bad("Content type does not match the file extension");
        }
        byte[] head = head(file);
        boolean ok = switch (canonical) {
            case "application/pdf" -> startsWith(head, "%PDF-".getBytes(StandardCharsets.US_ASCII));
            case "image/png" -> startsWith(head, PNG);
            case "image/jpeg" -> startsWith(head, JPEG);
            case "application/msword", "application/vnd.ms-excel" -> startsWith(head, OLE);
            case DOCX, XLSX -> startsWith(head, ZIP);
            default -> true; // csv: checked as text below
        };
        if (!ok) {
            throw bad("File content does not match its type");
        }
        if (canonical.equals(DOCX) || canonical.equals(XLSX)) {
            checkOoxml(file, canonical.equals(DOCX) ? "word/" : "xl/");
        } else if (canonical.equals("text/csv")) {
            checkCsv(file);
        }
        return new Checked(name, canonical);
    }

    private static byte[] head(MultipartFile file) {
        byte[] head = new byte[8];
        try (InputStream in = file.getInputStream()) {
            int n = in.readNBytes(head, 0, head.length);
            return Arrays.copyOf(head, n);
        } catch (IOException e) {
            throw bad("Could not read the file");
        }
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        return data.length >= prefix.length && Arrays.equals(Arrays.copyOf(data, prefix.length), prefix);
    }

    /** Reads only the zip directory: bounded entry count and declared size, safe names, an OOXML package layout. */
    private static void checkOoxml(MultipartFile file, String requiredPrefix) {
        Path tmp = null;
        try {
            tmp = Files.createTempFile("attachment-", ".zip");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try (ZipFile zip = new ZipFile(tmp.toFile())) {
                if (zip.size() > MAX_ZIP_ENTRIES) {
                    throw bad("The document archive is not acceptable");
                }
                long declared = 0;
                boolean contentTypes = false;
                boolean part = false;
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    String n = e.getName();
                    if (n.startsWith("/") || n.startsWith("\\") || n.contains("\\") || n.contains(":")
                            || Arrays.asList(n.split("/")).contains("..")) {
                        throw bad("The document archive is not acceptable");
                    }
                    if (e.getSize() < 0) {
                        throw bad("The document archive is not acceptable");
                    }
                    declared += e.getSize();
                    if (declared > MAX_ZIP_UNCOMPRESSED) {
                        throw bad("The document archive is not acceptable");
                    }
                    contentTypes |= n.equals("[Content_Types].xml");
                    part |= n.startsWith(requiredPrefix);
                }
                if (!contentTypes || !part) {
                    throw bad("File content does not match its type");
                }
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw bad("File content does not match its type");
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // temp file, best effort
                }
            }
        }
    }

    private static void checkCsv(MultipartFile file) {
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = file.getInputStream()) {
            // decode chunk by chunk, keeping an incomplete trailing multi-byte sequence for the next chunk
            byte[] pending = new byte[0];
            int n;
            while ((n = in.read(buf)) != -1) {
                byte[] chunk = new byte[pending.length + n];
                System.arraycopy(pending, 0, chunk, 0, pending.length);
                System.arraycopy(buf, 0, chunk, pending.length, n);
                for (int i = pending.length; i < chunk.length; i++) {
                    if (chunk[i] == 0) {
                        throw bad("File content does not match its type");
                    }
                }
                ByteBuffer bytes = ByteBuffer.wrap(chunk);
                if (decoder.decode(bytes, CharBuffer.allocate(chunk.length + 1), false).isError()) {
                    throw bad("File content does not match its type");
                }
                pending = Arrays.copyOfRange(chunk, bytes.position(), chunk.length);
            }
            if (pending.length > 0) {
                throw bad("File content does not match its type");
            }
        } catch (IOException e) {
            throw bad("Could not read the file");
        }
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
