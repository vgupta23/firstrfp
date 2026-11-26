package com.rfiportal.rfi;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Triggers {@link RfiDeadlineJob}; not registered at all when rfi.deadline.enabled=false (tests call the job directly). */
@Component
@ConditionalOnProperty(name = "rfi.deadline.enabled", havingValue = "true", matchIfMissing = true)
class RfiDeadlineScheduler {

    private final RfiDeadlineJob job;

    RfiDeadlineScheduler(RfiDeadlineJob job) {
        this.job = job;
    }

    @Scheduled(fixedDelayString = "${rfi.deadline.job-interval:60s}")
    void tick() {
        job.run();
    }
}
