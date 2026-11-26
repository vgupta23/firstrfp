package com.rfiportal.vendor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Triggers {@link QualificationExpiryJob}; not registered when rfi.vendor.expiry-enabled=false (tests call the job). */
@Component
@ConditionalOnProperty(name = "rfi.vendor.expiry-enabled", havingValue = "true", matchIfMissing = true)
class QualificationExpiryScheduler {

    private final QualificationExpiryJob job;

    QualificationExpiryScheduler(QualificationExpiryJob job) {
        this.job = job;
    }

    @Scheduled(fixedDelayString = "${rfi.vendor.expiry-job-interval:6h}")
    void tick() {
        job.run();
    }
}
