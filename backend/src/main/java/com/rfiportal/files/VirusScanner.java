package com.rfiportal.files;

import java.io.InputStream;

/** Scans an upload for malware. Implementations must fail closed: anything but a definite verdict is UNAVAILABLE. */
public interface VirusScanner {

    ScanResult scan(InputStream content);
}
