package com.rfiportal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * No tracked text file may contain a dev default credential. Walks `git ls-files` (so ignored local files such as .env or
 * DEFAULTS.md are not looked at). The forbidden literals are assembled from fragments so this file does not contain them.
 */
class NoSecretsInRepoTest {

    private static final Pattern BASE32 = Pattern.compile("(?<![A-Za-z0-9+/=_-])[A-Z2-7]{24,}(?![A-Za-z0-9+/=_-])");
    private static final Pattern CRYPTO_KEY_ASSIGNMENT = Pattern.compile("rfi\\.crypto\\.key\\s*=\\s*\\S");

    private static final List<String> FORBIDDEN = List.of(
            "dev-" + "backend" + "-secret",
            "rfiDev" + "Totp" + "Secret",
            "OJTGSRDF" + "OZKG65DQ" + "KNSWG4TF" + "OQYDAMBR",
            "KEYCLOAK_ADMIN" + "_PASSWORD: " + "admin");

    private static List<Path> trackedFiles() throws Exception {
        File repo = new File("..").getCanonicalFile();
        if (!new File(repo, ".git").exists()) {
            Assumptions.abort("not a git checkout; nothing to scan");
        }
        Process p = new ProcessBuilder("git", "ls-files", "-z").directory(repo).redirectErrorStream(false).start();
        byte[] out = p.getInputStream().readAllBytes();
        assertThat(p.waitFor()).isZero();
        List<Path> files = new ArrayList<>();
        for (String rel : new String(out, StandardCharsets.UTF_8).split("\0")) {
            if (rel.isEmpty() || rel.endsWith("package-lock.json") || rel.contains("node_modules/")
                    || rel.contains("/target/") || rel.contains("/dist/")) {
                continue;
            }
            Path f = repo.toPath().resolve(rel);
            if (Files.isRegularFile(f)) {
                files.add(f);
            }
        }
        return files;
    }

    private static String textOrNull(Path f) throws Exception {
        byte[] bytes = Files.readAllBytes(f);
        for (byte b : bytes) {
            if (b == 0) {
                return null; // binary
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    @Test
    void noTrackedFileContainsADevDefaultSecret() throws Exception {
        List<Path> files = trackedFiles();
        assertThat(files).as("tracked files found").isNotEmpty();
        List<String> findings = new ArrayList<>();
        for (Path f : files) {
            String text = textOrNull(f);
            if (text == null) {
                continue;
            }
            String name = f.getFileName().toString();
            boolean example = name.endsWith(".example");
            for (String bad : FORBIDDEN) {
                if (text.contains(bad)) {
                    findings.add(f + ": forbidden literal #" + FORBIDDEN.indexOf(bad));
                }
            }
            if (CRYPTO_KEY_ASSIGNMENT.matcher(text).find()) {
                findings.add(f + ": a fixed rfi.crypto.key value");
            }
            if (!example && BASE32.matcher(text).find()) {
                findings.add(f + ": a base32 string of 24 or more characters");
            }
        }
        assertThat(findings).as("secrets committed to the repository").isEmpty();
    }
}
