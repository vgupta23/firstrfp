package com.rfiportal.rfi;

import static org.assertj.core.api.Assertions.assertThat;

import com.rfiportal.AbstractIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Uses far-future years so counters never collide with RFIs created by other tests. */
class RfiNumberGeneratorTest extends AbstractIntegrationTest {

    @Autowired
    RfiNumberGenerator generator;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void resetCounters() {
        jdbc.update("DELETE FROM rfi_counter WHERE year IN (2926, 2927, 2928)");
    }

    @Test
    void next_isSequentialPerYear() {
        assertThat(generator.next(2926)).isEqualTo("RFI-2926-0001");
        assertThat(generator.next(2926)).isEqualTo("RFI-2926-0002");
        assertThat(generator.next(2927)).isEqualTo("RFI-2927-0001");
    }

    @Test
    void next_underConcurrency_producesNoDuplicates() throws Exception {
        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return generator.next(2928); // each call runs in its own transaction/connection
            }));
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        List<String> results = new ArrayList<>();
        for (Future<String> f : futures) {
            results.add(f.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        assertThat(results).doesNotHaveDuplicates().hasSize(n);
        assertThat(results).contains("RFI-2928-0001", "RFI-2928-0020");
    }
}
