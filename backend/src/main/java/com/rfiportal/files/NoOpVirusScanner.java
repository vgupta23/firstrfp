package com.rfiportal.files;

import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Only present when scanning is explicitly switched off (rfi.clamav.enabled=false); never the default. */
@Component
@ConditionalOnProperty(name = "rfi.clamav.enabled", havingValue = "false")
public class NoOpVirusScanner implements VirusScanner {

    private static final Logger log = LoggerFactory.getLogger(NoOpVirusScanner.class);

    public NoOpVirusScanner() {
        log.warn("Virus scanning is DISABLED (rfi.clamav.enabled=false): uploaded files are NOT scanned. "
                + "Do not run production like this.");
    }

    @Override
    public ScanResult scan(InputStream content) {
        return ScanResult.CLEAN;
    }
}
