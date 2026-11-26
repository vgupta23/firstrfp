package com.rfiportal.vendor;

import com.rfiportal.notify.DomainEvents.QualificationExpiring;
import com.rfiportal.notify.DomainEvents.QualificationsExpiring;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expires QUALIFIED vendors past qualifiedUntil and warns (once) those within 30 days of it. The whole run holds a
 * Postgres advisory transaction lock so two instances never both run; each vendor is handled in its own
 * transaction so one failure cannot block the others. Idempotent: a second run finds nothing to do. Time always
 * comes from the Clock passed in.
 */
@Component
public class QualificationExpiryJob {

    /** Constant key of the Postgres advisory lock that serialises this job across instances (distinct from RfiDeadlineJob). */
    public static final long LOCK_KEY = 7_154_003L;

    static final Duration WARNING_WINDOW = Duration.ofDays(30);

    private static final Logger log = LoggerFactory.getLogger(QualificationExpiryJob.class);

    private final JdbcTemplate jdbc;
    private final VendorService vendorService;
    private final VendorRepository vendors;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate outer;
    private final TransactionTemplate perVendor;

    public QualificationExpiryJob(JdbcTemplate jdbc, VendorService vendorService, VendorRepository vendors,
            ApplicationEventPublisher events, Clock clock, PlatformTransactionManager tm) {
        this.jdbc = jdbc;
        this.vendorService = vendorService;
        this.vendors = vendors;
        this.events = events;
        this.clock = clock;
        this.outer = new TransactionTemplate(tm);
        this.perVendor = new TransactionTemplate(tm);
        this.perVendor.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void run() {
        run(clock);
    }

    /** One pass at the given clock's time; does nothing when another instance holds the lock. */
    public void run(Clock at) {
        outer.executeWithoutResult(status -> {
            Boolean locked = jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class, LOCK_KEY);
            if (!Boolean.TRUE.equals(locked)) {
                return;
            }
            Instant now = at.instant();
            expireDue(now);
            warnSoon(now);
        });
    }

    private void expireDue(Instant now) {
        List<UUID> due = jdbc.queryForList(
                "select id from vendors where status = 'QUALIFIED' and qualified_until <= ? order by qualified_until",
                UUID.class, Timestamp.from(now));
        for (UUID id : due) {
            try {
                perVendor.executeWithoutResult(s -> vendorService.expire(id, now));
            } catch (RuntimeException e) {
                log.error("Expiry of vendor {} failed ({})", id, e.getClass().getSimpleName());
            }
        }
    }

    private void warnSoon(Instant now) {
        List<UUID> soon = jdbc.queryForList(
                "select id from vendors where status = 'QUALIFIED' and qualified_until > ? and qualified_until <= ? "
                        + "and expiry_warning_sent_at is null order by qualified_until",
                UUID.class, Timestamp.from(now), Timestamp.from(now.plus(WARNING_WINDOW)));
        List<UUID> warned = new ArrayList<>();
        for (UUID id : soon) {
            try {
                Boolean sent = perVendor.execute(s -> warn(id, now));
                if (Boolean.TRUE.equals(sent)) {
                    warned.add(id);
                }
            } catch (RuntimeException e) {
                log.error("Expiry warning for vendor {} failed ({})", id, e.getClass().getSimpleName());
            }
        }
        if (!warned.isEmpty()) {
            // published inside the outer transaction: Legal's single batch email goes out after this run commits
            events.publishEvent(new QualificationsExpiring(List.copyOf(warned)));
        }
    }

    private boolean warn(UUID id, Instant now) {
        Vendor v = vendors.findForUpdate(id).orElse(null);
        if (v == null || v.getStatus() != VendorStatus.QUALIFIED || v.getExpiryWarningSentAt() != null
                || v.getQualifiedUntil() == null || !v.getQualifiedUntil().isAfter(now)
                || v.getQualifiedUntil().isAfter(now.plus(WARNING_WINDOW))) {
            return false;
        }
        v.recordExpiryWarning(now);
        vendors.saveAndFlush(v);
        events.publishEvent(new QualificationExpiring(id, v.getQualifiedUntil()));
        return true;
    }
}
