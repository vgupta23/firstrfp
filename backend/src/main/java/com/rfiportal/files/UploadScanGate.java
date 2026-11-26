package com.rfiportal.files;

import java.io.IOException;
import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** The single choke point every upload path passes before anything is persisted: infected 400, unavailable 503. */
@Component
public class UploadScanGate {

    private static final Logger log = LoggerFactory.getLogger(UploadScanGate.class);

    private final VirusScanner scanner;

    public UploadScanGate(VirusScanner scanner) {
        this.scanner = scanner;
    }

    public void requireClean(MultipartFile file) {
        ScanResult result;
        try (InputStream in = file.getInputStream()) {
            result = scanner.scan(in);
        } catch (IOException e) {
            result = ScanResult.UNAVAILABLE;
        }
        switch (result) {
            case CLEAN -> { }
            case INFECTED -> {
                log.warn("Rejected an upload flagged as malware");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The file was rejected because it contains malware");
            }
            case UNAVAILABLE -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "File scanning is temporarily unavailable, please try again later");
        }
    }
}
