package com.rfiportal.vendor;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.web.multipart.MultipartFile;

/** Stores uploaded files. Implementations may be wrapped (e.g. a virus scanner in Task 18) before delegating. */
public interface DocumentStorage {

    /** Persists the file and returns an opaque path; the client file name never influences it. */
    String save(UUID vendorId, MultipartFile file) throws IOException;

    InputStream load(String path) throws IOException;

    /** Best-effort removal, used to compensate when the database write fails after a save. */
    void delete(String path);
}
