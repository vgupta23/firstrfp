package com.rfiportal.notify;

import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.notify.DomainEvents.AddendumPublished;
import com.rfiportal.notify.DomainEvents.AddendumReturned;
import com.rfiportal.notify.DomainEvents.AddendumSubmitted;
import com.rfiportal.notify.DomainEvents.ClarificationAnswered;
import com.rfiportal.notify.DomainEvents.ClarificationAsked;
import com.rfiportal.notify.DomainEvents.DeadlineReminders;
import com.rfiportal.notify.DomainEvents.QualificationExpiring;
import com.rfiportal.notify.DomainEvents.QualificationsExpiring;
import com.rfiportal.notify.DomainEvents.ResponseSubmitted;
import com.rfiportal.notify.DomainEvents.RfiApproved;
import com.rfiportal.notify.DomainEvents.RfiClosed;
import com.rfiportal.notify.DomainEvents.RfiPublished;
import com.rfiportal.notify.DomainEvents.RfiReturned;
import com.rfiportal.notify.DomainEvents.RfiSubmitted;
import com.rfiportal.notify.DomainEvents.VendorExpired;
import com.rfiportal.notify.DomainEvents.VendorQualified;
import com.rfiportal.notify.DomainEvents.VendorRejected;
import com.rfiportal.notify.EmailTemplates.Email;
import com.rfiportal.notify.EmailTemplates.RfiRef;
import com.rfiportal.qa.Clarification;
import com.rfiportal.qa.ClarificationRepository;
import com.rfiportal.rfi.Addendum;
import com.rfiportal.rfi.AddendumRepository;
import com.rfiportal.rfi.Rfi;
import com.rfiportal.rfi.ReminderLogRepository;
import com.rfiportal.rfi.RfiRepository;
import com.rfiportal.user.UserAccount;
import com.rfiportal.user.UserRepository;
import com.rfiportal.vendor.Vendor;
import com.rfiportal.vendor.VendorRepository;
import jakarta.annotation.PreDestroy;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends the workflow emails. Every listener runs after the originating transaction committed and hands the work to a
 * small dedicated executor (inline when rfi.notify.async=false, used by tests) so a slow SMTP or Keycloak never blocks
 * a request. Nothing here may propagate: failures are logged with event type and ids only.
 *
 * To support a new event add one listener method that calls dispatch(...) and one template in EmailTemplates.
 */
@Component
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final String LEGAL_ROLE = "legal_role";

    private final JavaMailSender mailSender;
    private final KeycloakAdminClient keycloak;
    private final RfiRepository rfis;
    private final AddendumRepository addenda;
    private final ClarificationRepository clarifications;
    private final VendorRepository vendors;
    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final ReminderLogRepository reminderLog;
    private final Clock clock;
    private final String baseUrl;
    private final String from;
    private final Executor executor;
    private final ThreadPoolTaskExecutor pool;

    public NotificationService(JavaMailSender mailSender, KeycloakAdminClient keycloak, RfiRepository rfis,
            AddendumRepository addenda, ClarificationRepository clarifications, VendorRepository vendors, UserRepository users, JdbcTemplate jdbc, ReminderLogRepository reminderLog, Clock clock,
            @Value("${rfi.public-base-url:http://localhost:5173}") String baseUrl,
            @Value("${rfi.notify.from:no-reply@rfi-portal.local}") String from,
            @Value("${rfi.notify.async:true}") boolean async,
            @Value("${rfi.notify.pool-size:2}") int poolSize,
            @Value("${rfi.notify.queue-capacity:200}") int queueCapacity) {
        this.mailSender = mailSender;
        this.keycloak = keycloak;
        this.rfis = rfis;
        this.addenda = addenda;
        this.clarifications = clarifications;
        this.vendors = vendors;
        this.users = users;
        this.jdbc = jdbc;
        this.reminderLog = reminderLog;
        this.clock = clock;
        this.baseUrl = baseUrl;
        this.from = from;
        if (async) {
            pool = new ThreadPoolTaskExecutor();
            pool.setThreadNamePrefix("notify-");
            pool.setCorePoolSize(poolSize);
            pool.setMaxPoolSize(poolSize);
            pool.setQueueCapacity(queueCapacity);
            pool.setWaitForTasksToCompleteOnShutdown(true);
            pool.setAwaitTerminationSeconds(30);
            pool.initialize();
            executor = pool;
        } else {
            pool = null;
            executor = new SyncTaskExecutor();
        }
    }

    @PreDestroy
    void shutdown() {
        if (pool != null) {
            pool.shutdown();
        }
    }

    // ---- listeners: one per event

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RfiSubmitted e) {
        dispatch("RfiSubmitted", e.rfiId(), () -> forRfi(e.rfiId(), EmailTemplates::submitted, this::legalEmails));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RfiApproved e) {
        dispatch("RfiApproved", e.rfiId(), () -> forRfi(e.rfiId(), EmailTemplates::approved, this::creatorEmail));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RfiReturned e) {
        dispatch("RfiReturned", e.rfiId(), () -> forRfi(e.rfiId(), EmailTemplates::returned, this::creatorEmail));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RfiPublished e) {
        dispatch("RfiPublished", e.rfiId(), () -> forRfi(e.rfiId(), EmailTemplates::published,
                rfi -> activeVendorEmails()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RfiClosed e) {
        dispatch("RfiClosed", e.rfiId(), () -> forRfi(e.rfiId(), EmailTemplates::closed,
                rfi -> vendorEmails("exists (select 1 from rfi_responses r where r.vendor_id = v.id "
                        + "and r.rfi_id = ? and r.status = 'SUBMITTED')", rfi.getId())));
    }

    /**
     * One batch per (RFI, kind). If the executor rejects the work the reminders would otherwise be lost (their
     * reminder_log rows already say "sent"), so those rows are deleted and the next job run retries them.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(DeadlineReminders e) {
        dispatch("DeadlineReminders", e.rfiId(), () -> {
            Rfi rfi = rfis.findById(e.rfiId()).orElseThrow(() -> new IllegalStateException("RFI not found"));
            if (rfi.getCloseAt() == null) {
                throw new IllegalStateException("RFI has no deadline");
            }
            RfiRef ref = new RfiRef(rfi.getId(), rfi.getRfiNumber(), rfi.getTitle(), null);
            return new Outgoing(EmailTemplates.deadlineReminder(ref, rfi.getCloseAt(), "1D".equals(e.kind()) ? 1 : 3, baseUrl),
                    vendorUserEmails(e.vendorIds()));
        }, () -> {
            try {
                reminderLog.delete(e.rfiId(), e.kind(), e.vendorIds());
            } catch (RuntimeException ex) {
                log.error("Notification DeadlineReminders for {} could not be rolled back ({})", e.rfiId(),
                        ex.getClass().getSimpleName());
            }
        });
    }

    /**
     * Every submit confirms to the vendor (with the stored submission time); only the first submission also tells
     * the RFI creator, so a re-submit never spams the SME.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(ResponseSubmitted e) {
        dispatch("ResponseSubmitted", e.rfiId(), () -> {
            Rfi rfi = rfis.findById(e.rfiId()).orElseThrow(() -> new IllegalStateException("RFI not found"));
            Instant at = jdbc.queryForObject("select submitted_at from rfi_responses where rfi_id = ? and vendor_id = ?",
                    java.sql.Timestamp.class, e.rfiId(), e.vendorId()).toInstant();
            RfiRef ref = new RfiRef(rfi.getId(), rfi.getRfiNumber(), rfi.getTitle(), null);
            return new Outgoing(EmailTemplates.responseConfirmation(ref, at, baseUrl), vendorUserEmails(List.of(e.vendorId())));
        });
        if (e.firstSubmission()) {
            dispatch("ResponseReceived", e.rfiId(),
                    () -> forRfi(e.rfiId(), EmailTemplates::responseReceived, this::creatorEmail));
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(AddendumSubmitted e) {
        dispatch("AddendumSubmitted", e.addendumId(),
                () -> forAddendum(e.rfiId(), e.addendumId(), EmailTemplates::addendumSubmitted, this::legalEmails));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(AddendumReturned e) {
        dispatch("AddendumReturned", e.addendumId(),
                () -> forAddendum(e.rfiId(), e.addendumId(), EmailTemplates::addendumReturned, this::creatorEmail));
    }

    /** One batch for all qualified vendors (sent per recipient), plus a note to the RFI creator. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(AddendumPublished e) {
        dispatch("AddendumPublished", e.addendumId(), () -> forAddendum(e.rfiId(), e.addendumId(),
                EmailTemplates::addendumPublished, rfi -> activeVendorEmails()));
        dispatch("AddendumApproved", e.addendumId(),
                () -> forAddendum(e.rfiId(), e.addendumId(), EmailTemplates::addendumApproved, this::creatorEmail));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(ClarificationAsked e) {
        dispatch("ClarificationAsked", e.clarificationId(), () -> {
            Rfi rfi = rfis.findById(e.rfiId()).orElseThrow(() -> new IllegalStateException("RFI not found"));
            Clarification c = clarifications.findById(e.clarificationId())
                    .orElseThrow(() -> new IllegalStateException("Clarification not found"));
            return new Outgoing(EmailTemplates.clarificationAsked(ref(rfi), c.getQuestionText(), baseUrl), creatorEmail(rfi));
        });
    }

    /** One batch to every qualified vendor (sent per recipient); edits of a published answer send nothing. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(ClarificationAnswered e) {
        if (!e.firstPublication()) {
            return;
        }
        dispatch("ClarificationAnswered", e.clarificationId(), () -> {
            Rfi rfi = rfis.findById(e.rfiId()).orElseThrow(() -> new IllegalStateException("RFI not found"));
            Clarification c = clarifications.findById(e.clarificationId())
                    .orElseThrow(() -> new IllegalStateException("Clarification not found"));
            return new Outgoing(EmailTemplates.clarificationPublished(ref(rfi), c.getPublicQuestionText(),
                    c.getAnswerText(), baseUrl), activeVendorEmails());
        });
    }

    private static RfiRef ref(Rfi rfi) {
        return new RfiRef(rfi.getId(), rfi.getRfiNumber(), rfi.getTitle(), null);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(VendorQualified e) {
        dispatch("VendorQualified", e.vendorId(), () -> forVendor(e.vendorId(), EmailTemplates::vendorQualified));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(VendorRejected e) {
        dispatch("VendorRejected", e.vendorId(), () -> forVendor(e.vendorId(), EmailTemplates::vendorRejected));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(VendorExpired e) {
        dispatch("VendorExpired", e.vendorId(), () -> forVendor(e.vendorId(), EmailTemplates::vendorExpired));
    }

    /** Tells the vendor (once) that the qualification expires on the given date. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(QualificationExpiring e) {
        dispatch("QualificationExpiring", e.vendorId(), () -> {
            Vendor v = vendors.findById(e.vendorId()).orElseThrow(() -> new IllegalStateException("Vendor not found"));
            List<String> to = users.findById(v.getUserId()).map(UserAccount::getEmail).map(List::of).orElse(List.of());
            return new Outgoing(EmailTemplates.qualificationExpiringVendor(v.getLegalName(), e.qualifiedUntil(), baseUrl), to);
        });
    }

    /** One batch email to Legal listing every vendor warned in this run. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(QualificationsExpiring e) {
        dispatch("QualificationsExpiring", e.vendorIds().isEmpty() ? null : e.vendorIds().get(0), () -> {
            List<EmailTemplates.ExpiringVendor> list = new java.util.ArrayList<>();
            for (Vendor v : vendors.findAllById(e.vendorIds())) {
                if (v.getQualifiedUntil() != null) {
                    list.add(new EmailTemplates.ExpiringVendor(v.getLegalName(), v.getQualifiedUntil()));
                }
            }
            list.sort(java.util.Comparator.comparing(EmailTemplates.ExpiringVendor::qualifiedUntil));
            return new Outgoing(EmailTemplates.qualificationsExpiring(list, baseUrl), keycloak.findEmailsByRole(LEGAL_ROLE));
        });
    }

    // ---- plumbing

    private record Outgoing(Email email, Collection<String> recipients) {}

    private interface RfiTemplate { Email render(RfiRef rfi, String baseUrl); }

    private interface AddendumTemplate { Email render(RfiRef rfi, EmailTemplates.AddendumRef addendum, String baseUrl); }

    private interface VendorTemplate { Email render(String legalName, String note, String baseUrl); }

    private interface Recipients { Collection<String> find(Rfi rfi); }

    private void dispatch(String eventType, UUID id, Supplier<Outgoing> work) {
        dispatch(eventType, id, work, () -> {});
    }

    private void dispatch(String eventType, UUID id, Supplier<Outgoing> work, Runnable onRejected) {
        try {
            executor.execute(() -> deliver(eventType, id, work));
        } catch (RuntimeException e) { // e.g. RejectedExecutionException when the queue is full
            log.error("Notification {} for {} was not scheduled ({})", eventType, id, e.getClass().getSimpleName());
            onRejected.run();
        }
    }

    private List<String> vendorUserEmails(Collection<UUID> vendorIds) {
        return jdbc.query(con -> {
            var ps = con.prepareStatement("select u.email from vendors v join users u on u.id = v.user_id "
                    + "where v.id = any (?)");
            ps.setArray(1, con.createArrayOf("uuid", vendorIds.toArray()));
            return ps;
        }, (rs, i) -> rs.getString(1));
    }

    private void deliver(String eventType, UUID id, Supplier<Outgoing> work) {
        Outgoing out;
        try {
            out = work.get();
        } catch (RuntimeException e) {
            log.error("Notification {} for {} could not be prepared ({})", eventType, id, e.getClass().getSimpleName());
            return;
        }
        for (String to : distinct(out.recipients())) {
            try {
                try {
                    new InternetAddress(to, true).validate();
                } catch (AddressException invalid) {
                    log.error("Notification {} for {} skipped an invalid recipient address ({})", eventType, id,
                            invalid.getClass().getSimpleName());
                    continue;
                }
                SimpleMailMessage m = new SimpleMailMessage();
                m.setFrom(from);
                m.setTo(to);
                m.setSubject(out.email().subject());
                m.setText(out.email().body());
                mailSender.send(m);
            } catch (RuntimeException e) {
                log.error("Notification {} for {} could not be sent to one recipient ({})", eventType, id,
                        e.getClass().getSimpleName());
            }
        }
    }

    private Outgoing forRfi(UUID rfiId, RfiTemplate template, Recipients recipients) {
        Rfi rfi = rfis.findById(rfiId).orElseThrow(() -> new IllegalStateException("RFI not found"));
        RfiRef ref = new RfiRef(rfi.getId(), rfi.getRfiNumber(), rfi.getTitle(), rfi.getLastReturnComment());
        return new Outgoing(template.render(ref, baseUrl), recipients.find(rfi));
    }

    private Outgoing forAddendum(UUID rfiId, UUID addendumId, AddendumTemplate template, Recipients recipients) {
        Rfi rfi = rfis.findById(rfiId).orElseThrow(() -> new IllegalStateException("RFI not found"));
        Addendum a = addenda.findById(addendumId).orElseThrow(() -> new IllegalStateException("Addendum not found"));
        RfiRef ref = new RfiRef(rfi.getId(), rfi.getRfiNumber(), rfi.getTitle(), null);
        EmailTemplates.AddendumRef adRef = new EmailTemplates.AddendumRef(a.getNumber(), a.getTitle(), a.getBody(),
                a.getNewCloseAt(), a.getReturnComment());
        return new Outgoing(template.render(ref, adRef, baseUrl), recipients.find(rfi));
    }

    private Outgoing forVendor(UUID vendorId, VendorTemplate template) {
        Vendor v = vendors.findById(vendorId).orElseThrow(() -> new IllegalStateException("Vendor not found"));
        List<String> to = users.findById(v.getUserId()).map(UserAccount::getEmail).map(List::of).orElse(List.of());
        return new Outgoing(template.render(v.getLegalName(), v.getDecisionNote(), baseUrl), to);
    }

    private Collection<String> legalEmails(Rfi rfi) { return keycloak.findEmailsByRole(LEGAL_ROLE); }

    private Collection<String> creatorEmail(Rfi rfi) {
        return users.findById(rfi.getCreatedBy()).map(UserAccount::getEmail).map(List::of).orElse(List.of());
    }

    /** Emails of vendors that are actively qualified right now (status QUALIFIED and not past qualified_until). */
    private List<String> activeVendorEmails() {
        return jdbc.queryForList("select u.email from vendors v join users u on u.id = v.user_id where "
                + com.rfiportal.vendor.VendorQualification.activeSql("v"), String.class,
                java.sql.Timestamp.from(clock.instant()));
    }

    private List<String> vendorEmails(String where, UUID rfiId) {
        String sql = "select u.email from vendors v join users u on u.id = v.user_id where " + where;
        return rfiId == null ? jdbc.queryForList(sql, String.class) : jdbc.queryForList(sql, String.class, rfiId);
    }

    /** Trimmed, non-blank, case-insensitively de-duplicated (first spelling wins). */
    private static Collection<String> distinct(Collection<String> emails) {
        Map<String, String> unique = new LinkedHashMap<>();
        for (String e : emails) {
            if (e != null && !e.isBlank()) {
                unique.putIfAbsent(e.strip().toLowerCase(Locale.ROOT), e.strip());
            }
        }
        return unique.values();
    }
}
