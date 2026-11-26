package com.rfiportal.files;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** Test scanner: content containing MARKER is infected; {@link #down} simulates an unreachable clamd. */
public class FakeVirusScanner implements VirusScanner {

    public static final String MARKER = "FAKE-MALWARE-SIGNATURE";

    public volatile boolean down;
    public final AtomicInteger scans = new AtomicInteger();

    public void reset() {
        down = false;
        scans.set(0);
    }

    @Override
    public ScanResult scan(InputStream content) {
        scans.incrementAndGet();
        if (down) {
            return ScanResult.UNAVAILABLE;
        }
        try {
            String text = new String(content.readAllBytes(), StandardCharsets.ISO_8859_1);
            return text.contains(MARKER) ? ScanResult.INFECTED : ScanResult.CLEAN;
        } catch (IOException e) {
            return ScanResult.UNAVAILABLE;
        }
    }
}
