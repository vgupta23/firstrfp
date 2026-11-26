package com.rfiportal.files;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * clamd INSTREAM client: "zINSTREAM\0", then chunks of [4-byte big-endian length][data], then a zero-length chunk.
 * The reply is "stream: OK", "stream: &lt;signature&gt; FOUND" or an ERROR line. Anything that is not a definite
 * OK/FOUND (refused, timeout, ERROR, stream longer than clamd's StreamMaxLength) is UNAVAILABLE, so callers fail closed.
 */
@Component
@ConditionalOnProperty(name = "rfi.clamav.enabled", havingValue = "true", matchIfMissing = true)
public class ClamAvScanner implements VirusScanner {

    private static final Logger log = LoggerFactory.getLogger(ClamAvScanner.class);
    /** Anchored: exactly "stream: <signature> FOUND", no substring matching on arbitrary text. */
    private static final java.util.regex.Pattern FOUND = java.util.regex.Pattern.compile("stream: \\S+ FOUND");
    private static final int CHUNK = 64 * 1024;
    private static final int MAX_REPLY = 4096;
    /** Closes sockets whose peer stalls on a write (the socket read timeout only covers reads). */
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "clamav-watchdog");
        t.setDaemon(true);
        return t;
    });

    private final String host;
    private final int port;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final long totalTimeoutMs;
    private final long maxStreamBytes;

    @Autowired
    public ClamAvScanner(@Value("${rfi.clamav.host:localhost}") String host,
            @Value("${rfi.clamav.port:3310}") int port,
            @Value("${rfi.clamav.total-timeout-ms:120000}") long totalTimeoutMs,
            @Value("${rfi.clamav.max-stream-bytes:27262976}") long maxStreamBytes) {
        this(host, port, 2_000, 30_000, totalTimeoutMs, maxStreamBytes);
    }

    public ClamAvScanner(String host, int port, int connectTimeoutMs, int readTimeoutMs, long totalTimeoutMs,
            long maxStreamBytes) {
        this.host = host;
        this.port = port;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.totalTimeoutMs = totalTimeoutMs;
        this.maxStreamBytes = maxStreamBytes;
    }

    @Override
    public ScanResult scan(InputStream content) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);
            ScheduledFuture<?> watchdog = WATCHDOG.schedule(() -> close(socket), totalTimeoutMs, TimeUnit.MILLISECONDS);
            try {
                OutputStream out = new BufferedOutputStream(socket.getOutputStream(), CHUNK + 8);
                out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
                byte[] buf = new byte[CHUNK];
                long total = 0;
                int n;
                while ((n = content.read(buf)) != -1) {
                    if (n == 0) {
                        continue;
                    }
                    total += n;
                    if (total > maxStreamBytes) {
                        log.warn("File exceeds the scanner stream limit; treating as unavailable");
                        return ScanResult.UNAVAILABLE;
                    }
                    out.write(ByteBuffer.allocate(4).putInt(n).array());
                    out.write(buf, 0, n);
                }
                out.write(new byte[4]);
                out.flush();
                return parse(readReply(socket.getInputStream()));
            } finally {
                watchdog.cancel(false);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("ClamAV scan unavailable: {}", e.toString());
            return ScanResult.UNAVAILABLE;
        }
    }

    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) > 0 && reply.size() < MAX_REPLY) {
            reply.write(b);
        }
        return reply.toString(StandardCharsets.UTF_8).strip();
    }

    static ScanResult parse(String reply) {
        if ("stream: OK".equals(reply)) {
            return ScanResult.CLEAN;
        }
        if (FOUND.matcher(reply).matches()) {
            return ScanResult.INFECTED;
        }
        log.warn("Unexpected ClamAV reply: {}", reply.length() > 200 ? reply.substring(0, 200) : reply);
        return ScanResult.UNAVAILABLE;
    }

    private static void close(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // best effort
        }
    }
}
