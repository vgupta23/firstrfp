package com.rfiportal.vendor;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.web.multipart.MultipartFile;

/** Stores uploaded files. Implementations may be wrapped (callers scan with UploadScanGate before saving). */
public interface DocumentStorage {

    /** Persists the file and returns an opaque path; the client file name never influences it. */
    default String save(UUID vendorId, MultipartFile file) throws IOException {
        return save(vendorId.toString(), file);
    }

    /**
     * Persists the file under a relative directory chosen by the server (never by the client) with a generated name,
     * and returns the opaque path. A partially written file is removed if the write fails.
     */
    String save(String directory, MultipartFile file) throws IOException;

    InputStream load(String path) throws IOException;

    /** Best-effort removal, used to compensate when the database write fails after a save. */
    void delete(String path);
}
