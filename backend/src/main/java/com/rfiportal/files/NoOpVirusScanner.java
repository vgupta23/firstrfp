package com.rfiportal.files;

import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Only present when scanning is explicitly switched off (rfi.clamav.enabled=false); never the default. It refuses to
 * start unless the active profile is dev or test, or rfi.clamav.allow-disabled=true is set deliberately, so a stray
 * environment variable can never silently turn scanning off in production.
 */
@Component
@ConditionalOnProperty(name = "rfi.clamav.enabled", havingValue = "false")
public class NoOpVirusScanner implements VirusScanner {

    private static final Logger log = LoggerFactory.getLogger(NoOpVirusScanner.class);

    public NoOpVirusScanner(Environment env) {
        boolean devOrTest = env.acceptsProfiles(Profiles.of("dev", "test"));
        boolean override = env.getProperty("rfi.clamav.allow-disabled", Boolean.class, false);
        if (!devOrTest && !override) {
            throw new IllegalStateException("Refusing to start: virus scanning is disabled (rfi.clamav.enabled=false) "
                    + "but the active profile is neither 'dev' nor 'test'. Enable ClamAV, or set "
                    + "rfi.clamav.allow-disabled=true if running without scanning is a deliberate decision.");
        }
        log.warn("Virus scanning is DISABLED (rfi.clamav.enabled=false): uploaded files are NOT scanned. "
                + "Do not run production like this.");
    }

    @Override
    public ScanResult scan(InputStream content) {
        return ScanResult.CLEAN;
    }
}
