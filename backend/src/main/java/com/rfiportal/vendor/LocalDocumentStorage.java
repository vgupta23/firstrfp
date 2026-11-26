package com.rfiportal.vendor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class LocalDocumentStorage implements DocumentStorage {

    private final Path root;

    public LocalDocumentStorage(@Value("${rfi.storage.dir}") String dir) {
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    @Override
    public String save(String directory, MultipartFile file) throws IOException {
        Path dir = resolve(directory);
        Files.createDirectories(dir);
        String name = UUID.randomUUID().toString();
        Path target = dir.resolve(name);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(target); // never leave a partially written file behind
            } catch (IOException ignored) {
                // best effort
            }
            throw e;
        }
        return directory + "/" + name;
    }

    @Override
    public InputStream load(String path) throws IOException {
        return Files.newInputStream(resolve(path));
    }

    @Override
    public void delete(String path) {
        try {
            Files.deleteIfExists(resolve(path));
        } catch (IOException | RuntimeException ignored) {
            // best effort
        }
    }

    private Path resolve(String path) {
        Path p = root.resolve(path).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Path escapes storage root");
        }
        return p;
    }
}
