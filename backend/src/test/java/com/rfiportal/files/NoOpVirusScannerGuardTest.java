package com.rfiportal.files;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Scanning may only be switched off for dev/test, or with an explicit, deliberate override. */
class NoOpVirusScannerGuardTest {

    private static final String[] LOUD = {"com.rfiportal.files.NoOpVirusScanner",
        "org.springframework.context.annotation.AnnotationConfigApplicationContext"};
    private static final java.util.Map<String, ch.qos.logback.classic.Level> saved = new java.util.HashMap<>();

    /** The refusals and WARNs are provoked on purpose; keep them out of the build output. */
    @BeforeAll
    static void quiet() {
        for (String name : LOUD) {
            ch.qos.logback.classic.Logger l = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(name);
            saved.put(name, l.getLevel());
            l.setLevel(ch.qos.logback.classic.Level.OFF);
        }
    }

    @AfterAll
    static void loud() {
        saved.forEach((name, level) -> ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(name)).setLevel(level));
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(NoOpVirusScanner.class)
            .withPropertyValues("rfi.clamav.enabled=false");

    @Test
    void refusesToStartWithoutDevOrTestProfileOrOverride() {
        runner.run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                    .rootCause().hasMessageContaining("rfi.clamav.enabled=false")
                    .hasMessageContaining("rfi.clamav.allow-disabled=true");
        });
        runner.withPropertyValues("spring.profiles.active=prod").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void startsInDevAndTestProfiles() {
        runner.withPropertyValues("spring.profiles.active=dev")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(NoOpVirusScanner.class));
        runner.withPropertyValues("spring.profiles.active=test")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(NoOpVirusScanner.class));
    }

    @Test
    void startsWithExplicitOverride() {
        runner.withPropertyValues("rfi.clamav.allow-disabled=true")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(NoOpVirusScanner.class));
    }

    @Test
    void notPresentWhenScanningIsEnabled() {
        new ApplicationContextRunner().withUserConfiguration(NoOpVirusScanner.class)
                .run(ctx -> assertThat(ctx).doesNotHaveBean(NoOpVirusScanner.class));
    }
}
