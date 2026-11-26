package com.rfiportal.files;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FileNamesTest {

    @Test
    void stripsBidiControls() {
        // right-to-left override disguising "exe.pdf" as "fdp.exe"
        assertThat(FileNames.sanitize("report\u202Efdp.exe")).isEqualTo("reportfdp.exe");
        assertThat(FileNames.sanitize("a\u202A\u202B\u202C\u202D\u202Eb\u2066\u2067\u2068\u2069c\u200E\u200F.pdf"))
                .isEqualTo("abc.pdf");
    }

    @Test
    void stripsC1AndAsciiControlsAndQuotes() {
        assertThat(FileNames.sanitize("a\u0080b\u009Fc\u0085d\u0000e\nf\"g.pdf")).isEqualTo("abcdefg.pdf");
    }

    @Test
    void stripsDirectories_andFallsBack() {
        assertThat(FileNames.sanitize("../../etc/x.pdf")).isEqualTo("x.pdf");
        assertThat(FileNames.sanitize("C:\\temp\\y.pdf")).isEqualTo("y.pdf");
        assertThat(FileNames.sanitize("\u202E\u0085")).isEqualTo("document");
        assertThat(FileNames.sanitize(null)).isEqualTo("document");
    }

    @Test
    void truncation_neverSplitsASurrogatePair() {
        String emoji = "\uD83D\uDE00"; // one code point, two chars
        // 254 'a' then an emoji straddling the 255 boundary
        String name = "a".repeat(254) + emoji + ".pdf";
        String out = FileNames.sanitize(name);
        assertThat(out).hasSizeLessThanOrEqualTo(255).endsWith(".pdf");
        assertThat(out.codePoints().noneMatch(cp -> cp >= 0xD800 && cp <= 0xDFFF)).as("no lone surrogate").isTrue();
        // the cut falls right after the 251 'a's + ext, with a pair that fits entirely
        assertThat(FileNames.sanitize("a".repeat(250) + emoji + emoji + ".pdf")).hasSizeLessThanOrEqualTo(255);
        assertThat(FileNames.sanitize("a".repeat(400) + ".pdf")).hasSize(255).endsWith(".pdf");
    }
}
