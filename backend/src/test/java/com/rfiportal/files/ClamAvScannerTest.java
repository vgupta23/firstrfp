package com.rfiportal.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The clamd INSTREAM protocol against a tiny in-test TCP server. */
class ClamAvScannerTest {

    /** What the fake clamd received: the command and the reassembled payload. */
    record Received(String command, byte[] payload, int chunks, boolean terminated) {}

    private ServerSocket server;
    private CompletableFuture<Received> received;

    @AfterEach
    void close() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    private int serve(byte[] reply, boolean readAll) throws IOException {
        server = new ServerSocket(0);
        received = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            try (Socket s = server.accept()) {
                DataInputStream in = new DataInputStream(s.getInputStream());
                if (!readAll) {
                    in.readNBytes(10); // swallow the command, then say nothing at all
                    Thread.sleep(3_000);
                    return;
                }
                ByteArrayOutputStream cmd = new ByteArrayOutputStream();
                int b;
                while ((b = in.read()) > 0) {
                    cmd.write(b);
                }
                ByteArrayOutputStream payload = new ByteArrayOutputStream();
                int chunks = 0;
                boolean terminated = false;
                while (true) {
                    int len = in.readInt();
                    if (len == 0) {
                        terminated = true;
                        break;
                    }
                    payload.write(in.readNBytes(len));
                    chunks++;
                }
                received.complete(new Received(cmd.toString(StandardCharsets.US_ASCII), payload.toByteArray(), chunks,
                        terminated));
                OutputStream out = s.getOutputStream();
                out.write(reply);
                out.flush();
            } catch (Exception e) {
                received.completeExceptionally(e);
            }
        });
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    private static ClamAvScanner scanner(int port, int readTimeoutMs) {
        return new ClamAvScanner("localhost", port, 500, readTimeoutMs, 10_000, 27_262_976L);
    }

    private static byte[] reply(String text) {
        return (text + "\0").getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void ok_isClean_andSendsInstreamWithChunkFraming() throws Exception {
        int port = serve(reply("stream: OK"), true);
        byte[] data = new byte[150_000]; // more than two 64 KB chunks
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }
        assertThat(scanner(port, 5_000).scan(new ByteArrayInputStream(data))).isEqualTo(ScanResult.CLEAN);
        Received r = received.get(5, TimeUnit.SECONDS);
        assertThat(r.command()).isEqualTo("zINSTREAM");
        assertThat(r.payload()).isEqualTo(data);
        assertThat(r.chunks()).isGreaterThanOrEqualTo(3);
        assertThat(r.terminated()).isTrue();
    }

    @Test
    void found_isInfected() throws Exception {
        int port = serve(reply("stream: Win.Test.EICAR_HDB-1 FOUND"), true);
        assertThat(scanner(port, 5_000).scan(new ByteArrayInputStream("x".getBytes()))).isEqualTo(ScanResult.INFECTED);
    }

    @Test
    void emptyStream_isStillTerminated() throws Exception {
        int port = serve(reply("stream: OK"), true);
        assertThat(scanner(port, 5_000).scan(InputStream.nullInputStream())).isEqualTo(ScanResult.CLEAN);
        assertThat(received.get(5, TimeUnit.SECONDS).terminated()).isTrue();
    }

    @Test
    void error_isUnavailable() throws Exception {
        int port = serve(reply("INSTREAM size limit exceeded. ERROR"), true);
        assertThat(scanner(port, 5_000).scan(new ByteArrayInputStream("x".getBytes()))).isEqualTo(ScanResult.UNAVAILABLE);
    }

    @Test
    void garbageOrEmptyReply_isUnavailable() throws Exception {
        int port = serve(new byte[0], true);
        assertThat(scanner(port, 5_000).scan(new ByteArrayInputStream("x".getBytes()))).isEqualTo(ScanResult.UNAVAILABLE);
    }

    @Test
    void connectionRefused_isUnavailable() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        assertThat(scanner(port, 5_000).scan(new ByteArrayInputStream("x".getBytes()))).isEqualTo(ScanResult.UNAVAILABLE);
    }

    @Test
    void noReplyWithinReadTimeout_isUnavailable() throws Exception {
        int port = serve(new byte[0], false);
        long start = System.nanoTime();
        assertThat(scanner(port, 300).scan(new ByteArrayInputStream("x".getBytes()))).isEqualTo(ScanResult.UNAVAILABLE);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(2_500);
    }

    @Test
    void streamLongerThanTheLimit_isUnavailable_andNeverSentAsClean() throws Exception {
        int port = serve(reply("stream: OK"), true);
        ClamAvScanner small = new ClamAvScanner("localhost", port, 500, 2_000, 10_000, 1_000);
        assertThat(small.scan(new ByteArrayInputStream(new byte[5_000]))).isEqualTo(ScanResult.UNAVAILABLE);
    }

    @Test
    void unexpectedOrAmbiguousReplies_areNeverCleanOrInfected() throws Exception {
        for (String reply : new String[] {"UNKNOWN COMMAND", "stream: OK extra", "stream: OK FOUND", "OK",
                "stream: Sig.A FOUND ERROR", "lstat() failed: FOUND. ERROR", "stream: two words FOUND", "stream:  FOUND",
                "stream: ERROR", "FOUND", "Sig FOUND"}) {
            int port = serve(reply(reply), true);
            ScanResult r = scanner(port, 5_000).scan(new ByteArrayInputStream("x".getBytes()));
            // "stream: OK FOUND" is a FOUND line for a signature called OK; every other reply must fail closed
            assertThat(r).as(reply).isEqualTo(reply.equals("stream: OK FOUND") ? ScanResult.INFECTED : ScanResult.UNAVAILABLE);
            server.close();
        }
    }

    @Test
    void peerClosingMidStream_isUnavailable() throws Exception {
        server = new ServerSocket(0);
        Thread t = new Thread(() -> {
            try (Socket s = server.accept()) {
                s.getInputStream().readNBytes(1000); // take some of the stream, then hang up
            } catch (Exception ignored) {
                // test server
            }
        });
        t.setDaemon(true);
        t.start();
        ClamAvScanner sc = new ClamAvScanner("localhost", server.getLocalPort(), 500, 2_000, 10_000, 100_000_000L);
        assertThat(sc.scan(new ByteArrayInputStream(new byte[20_000_000]))).isEqualTo(ScanResult.UNAVAILABLE);
    }
}
