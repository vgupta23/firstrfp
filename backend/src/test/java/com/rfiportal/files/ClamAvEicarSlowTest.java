package com.rfiportal.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * Real clamd. The image downloads its signature database on first start (minutes), so this is excluded by default:
 * ./mvnw test -Dtest.excluded.groups=keycloak -Dgroups=slow
 */
@Tag("slow")
class ClamAvEicarSlowTest {

    private static final String EICAR =
            "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";

    @Test
    void eicarIsInfected_andCleanContentIsClean() {
        try (GenericContainer<?> clamd = new GenericContainer<>("clamav/clamav:1.4.7")
                .withExposedPorts(3310)
                .waitingFor(Wait.forLogMessage(".*socket found, clamd started.*\\n", 1)
                        .withStartupTimeout(Duration.ofMinutes(15)))) {
            clamd.start();
            ClamAvScanner scanner = new ClamAvScanner(clamd.getHost(), clamd.getMappedPort(3310), 2_000, 30_000,
                    120_000, 27_262_976L);
            assertThat(scanner.scan(new ByteArrayInputStream(EICAR.getBytes(StandardCharsets.US_ASCII))))
                    .isEqualTo(ScanResult.INFECTED);
            assertThat(scanner.scan(new ByteArrayInputStream("hello, harmless".getBytes(StandardCharsets.US_ASCII))))
                    .isEqualTo(ScanResult.CLEAN);
        }
    }
}
