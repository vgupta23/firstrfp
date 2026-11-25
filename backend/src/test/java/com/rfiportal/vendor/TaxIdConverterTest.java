package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class TaxIdConverterTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private final TaxIdConverter converter = new TaxIdConverter(KEY);

    @Test
    void roundTrips() {
        String enc = converter.convertToDatabaseColumn("12-3456789");
        assertThat(enc).doesNotContain("3456789");
        assertThat(converter.convertToEntityAttribute(enc)).isEqualTo("12-3456789");
    }

    @Test
    void usesRandomIv_soSamePlaintextEncryptsDifferently() {
        assertThat(converter.convertToDatabaseColumn("12-3456789"))
                .isNotEqualTo(converter.convertToDatabaseColumn("12-3456789"));
    }

    @Test
    void tamperedCiphertext_isRejected() {
        byte[] raw = Base64.getDecoder().decode(converter.convertToDatabaseColumn("12-3456789"));
        raw[raw.length - 1] ^= 1;
        String tampered = Base64.getEncoder().encodeToString(raw);
        assertThatThrownBy(() -> converter.convertToEntityAttribute(tampered)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void hash_isDeterministic_normalised_andKeyed() {
        assertThat(converter.hash("12-3456789")).isEqualTo(converter.hash(" 12 3456789 "));
        assertThat(converter.hash("12-3456789")).isNotEqualTo(converter.hash("12-3456780"));
        TaxIdConverter other = new TaxIdConverter(Base64.getEncoder().encodeToString(new byte[] {1, 2, 3, 4, 5, 6, 7, 8,
            9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32}));
        assertThat(other.hash("12-3456789")).isNotEqualTo(converter.hash("12-3456789"));
    }

    @Test
    void nullsPassThrough() {
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
    }

    @Test
    void wrongKeyLength_isRejected() {
        assertThatThrownBy(() -> new TaxIdConverter(Base64.getEncoder().encodeToString(new byte[16])))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
