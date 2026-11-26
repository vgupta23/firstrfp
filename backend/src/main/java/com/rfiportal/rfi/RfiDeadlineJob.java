package com.rfiportal.rfi;

import com.rfiportal.notify.DomainEvents.DeadlineReminders;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
 * Closes RFIs whose deadline passed and sends the 3-day / 1-day reminders. The whole run holds a Postgres advisory
 * transaction lock so two instances never both run; each RFI is then handled in its own transaction so one failure
 * cannot block the others. Time always comes from the injected Clock.
 */
@Component
public class RfiDeadlineJob {

    /** Constant key of the Postgres advisory lock that serialises the job across instances. */
    public static final long LOCK_KEY = 7_154_002L;

    private static final Logger log = LoggerFactory.getLogger(RfiDeadlineJob.class);
    private static final Duration THREE_DAYS = Duration.ofDays(3);
    private static final Duration ONE_DAY = Duration.ofDays(1);

    private final JdbcTemplate jdbc;
    private final RfiWorkflowService workflow;
    private final RfiRepository rfis;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate outer;
    private final TransactionTemplate perRfi;

    public RfiDeadlineJob(JdbcTemplate jdbc, RfiWorkflowService workflow, RfiRepository rfis,
            ApplicationEventPublisher events, Clock clock, PlatformTransactionManager tm) {
        this.jdbc = jdbc;
        this.workflow = workflow;
        this.rfis = rfis;
        this.events = events;
        this.clock = clock;
        this.outer = new TransactionTemplate(tm);
        this.perRfi = new TransactionTemplate(tm);
        this.perRfi.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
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
            closeExpired(now);
            sendReminders(now);
        });
    }

    private void closeExpired(Instant now) {
        List<UUID> due = jdbc.queryForList(
                "select id from rfis where status = 'PUBLISHED' and close_at <= ? order by close_at", UUID.class,
                java.sql.Timestamp.from(now));
        for (UUID id : due) {
            try {
                workflow.closeExpired(id, now);
            } catch (RuntimeException e) {
                log.error("Auto-close of RFI {} failed ({})", id, e.getClass().getSimpleName());
            }
        }
    }

    private void sendReminders(Instant now) {
        List<UUID> soon = jdbc.queryForList(
                "select id from rfis where status = 'PUBLISHED' and close_at > ? and close_at <= ? order by close_at",
                UUID.class, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now.plus(THREE_DAYS)));
        for (UUID id : soon) {
            try {
                perRfi.executeWithoutResult(s -> remind(id, now));
            } catch (RuntimeException e) {
                log.error("Reminders for RFI {} failed ({})", id, e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Within 1 day the "1D" reminder applies, between 1 and 3 days the "3D" one; an RFI first seen inside the last day
     * therefore only ever gets "1D". The log row is inserted first and the event only published when it really inserted.
     */
    private void remind(UUID rfiId, Instant now) {
        Rfi rfi = rfis.findForUpdate(rfiId).orElse(null);
        if (rfi == null || rfi.getStatus() != RfiStatus.PUBLISHED || rfi.getCloseAt() == null
                || !rfi.getCloseAt().isAfter(now) || rfi.getCloseAt().isAfter(now.plus(THREE_DAYS))) {
            return;
        }
        String kind = rfi.getCloseAt().isAfter(now.plus(ONE_DAY)) ? "3D" : "1D";
        // Vendors who have no SUBMITTED response: DRAFT and WITHDRAWN responses still count as "no response yet",
        // so those vendors keep getting reminders. One statement inserts the log rows and returns only the vendors
        // that really got a new row, so each (rfi, vendor, kind) is reminded once even across concurrent runs.
        List<UUID> inserted = jdbc.queryForList(
                "insert into reminder_log (rfi_id, vendor_id, kind, sent_at) "
                        + "select ?::uuid, v.id, ?::varchar, ?::timestamptz from vendors v where " + com.rfiportal.vendor.VendorQualification.activeSql("v")
                        + " and not exists (select 1 from rfi_responses r where r.rfi_id = ?::uuid and r.vendor_id = v.id "
                        + "and r.status = 'SUBMITTED') on conflict do nothing returning vendor_id",
                UUID.class, rfiId, kind, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now), rfiId);
        if (!inserted.isEmpty()) {
            events.publishEvent(new DeadlineReminders(rfiId, kind, List.copyOf(inserted)));
        }
    }
}
