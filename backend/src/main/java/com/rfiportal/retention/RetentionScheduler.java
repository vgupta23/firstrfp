package com.rfiportal.retention;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Triggers {@link RetentionJob}; not registered when rfi.retention.enabled=false (tests call the job directly). */
@Component
@ConditionalOnProperty(name = "rfi.retention.enabled", havingValue = "true", matchIfMissing = true)
class RetentionScheduler {

    private final RetentionJob job;

    RetentionScheduler(RetentionJob job) {
        this.job = job;
    }

    @Scheduled(fixedDelayString = "${rfi.retention.job-interval:24h}", initialDelayString = "${rfi.retention.initial-delay:5m}")
    void tick() {
        job.run();
    }
}
