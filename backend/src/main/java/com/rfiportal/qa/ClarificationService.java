package com.rfiportal.qa;

import com.rfiportal.audit.AuditService;
import com.rfiportal.files.AttachmentService;
import com.rfiportal.notify.DomainEvents.ClarificationAnswered;
import com.rfiportal.notify.DomainEvents.ClarificationAsked;
import com.rfiportal.rfi.Rfi;
import com.rfiportal.rfi.RfiRepository;
import com.rfiportal.rfi.RfiStatus;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.Vendor;
import com.rfiportal.vendor.VendorRepository;
import com.rfiportal.vendor.VendorStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Vendor clarification Q&A. Every mutation takes the RFI row lock first (same order as the RFI workflow and addenda),
 * then reads the clarification fresh, so per-vendor limits and state checks are race-free.
 */
@Service
public class ClarificationService {

    static final int MAX_PER_VENDOR = 20;
    static final int RATE_MAX = 5;
    static final Duration RATE_WINDOW = Duration.ofMinutes(1);

    /** The single source of truth for clarification transitions. */
    public enum Action {
        ANSWER(Set.of(ClarificationStatus.OPEN, ClarificationStatus.ANSWERED, ClarificationStatus.UNPUBLISHED),
                ClarificationStatus.ANSWERED),
        UNPUBLISH(Set.of(ClarificationStatus.ANSWERED), ClarificationStatus.UNPUBLISHED);

        final Set<ClarificationStatus> from;
        final ClarificationStatus to;

        Action(Set<ClarificationStatus> from, ClarificationStatus to) {
            this.from = from;
            this.to = to;
        }
    }

    /** Validates the action against the table, applies it and returns the real previous status (409 if invalid). */
    public static ClarificationStatus apply(Clarification c, Action action) {
        ClarificationStatus from = c.getStatus();
        if (!action.from.contains(from)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot " + action.name().toLowerCase(Locale.ROOT) + " a clarification in status " + from);
        }
        c.changeStatus(action.to);
        return from;
    }

    /** Everything staff may see, including the asker and the original text. */
    public record StaffClarification(UUID id, UUID rfiId, UUID askedByVendorId, String askedByVendorLegalName,
            String questionText, String publicQuestionText, String answerText, ClarificationStatus status,
            Instant askedAt, Instant answeredAt, Instant lastEditedAt, UUID answeredBy, Instant unpublishedAt, UUID unpublishedBy) {}

    public record PublishedItem(String publicQuestionText, String answerText, Instant answeredAt) {}

    /** A vendor's own question; status is PENDING, ANSWERED or WITHDRAWN_BY_STAFF. */
    public record OwnItem(String questionText, String status, Instant askedAt) {}

    public record VendorClarifications(List<PublishedItem> published, List<OwnItem> mine) {}

    private final ClarificationRepository clarifications;
    private final RfiRepository rfis;
    private final VendorRepository vendors;
    private final AttachmentService visibility;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Deque<Instant>> recentAsks = new ConcurrentHashMap<>();
    private volatile Instant lastSweep;

    public ClarificationService(ClarificationRepository clarifications, RfiRepository rfis, VendorRepository vendors,
            AttachmentService visibility, AuditService audit, ApplicationEventPublisher events, Clock clock) {
        this.clarifications = clarifications;
        this.rfis = rfis;
        this.vendors = vendors;
        this.visibility = visibility;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public OwnItem ask(CurrentUser me, UUID rfiId, String question) {
        Vendor vendor = qualifiedVendor(me);
        Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(ClarificationService::rfiNotFound);
        if (!visibility.vendorMaySeeRfiFiles(me, rfi)) {
            throw rfiNotFound();
        }
        Instant now = clock.instant();
        if (rfi.getStatus() != RfiStatus.PUBLISHED || rfi.getCloseAt() == null || !rfi.getCloseAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This RFI is no longer accepting questions");
        }
        if (clarifications.countByRfiIdAndAskedByVendorId(rfiId, vendor.getId()) >= MAX_PER_VENDOR) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "You have reached the limit of " + MAX_PER_VENDOR + " questions for this RFI");
        }
        if (!acquireRate(vendor.getId(), now)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "You are asking too quickly; please wait a minute and try again");
        }
        // the slot is only kept if this transaction commits: a failed ask must not count against the guard
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    releaseRate(vendor.getId(), now);
                }
            }
        });
        Clarification c = clarifications.saveAndFlush(new Clarification(rfiId, vendor.getId(), question.strip(), now));
        Map<String, Object> detail = new HashMap<>();
        detail.put("rfiId", rfiId.toString());
        detail.put("vendorId", vendor.getId().toString());
        audit.record("CLARIFICATION", c.getId(), "CLARIFICATION_ASKED", me.userId(), detail);
        events.publishEvent(new ClarificationAsked(rfiId, c.getId()));
        return own(c);
    }

    @Transactional
    public StaffClarification answer(CurrentUser me, UUID id, String publicQuestion, String answerText) {
        Locked l = lockFor(id);
        requireOwner(me, l.rfi());
        ClarificationStatus from = apply(l.clarification(), Action.ANSWER);
        requirePublishedOrClosed(l.rfi());
        boolean first = from != ClarificationStatus.ANSWERED;
        l.clarification().publish(publicQuestion.strip(), answerText.strip(), clock.instant(), me.userId(), first);
        Map<String, Object> detail = baseDetail(l.clarification());
        detail.put("kind", first ? "first" : "edited");
        audit.record("CLARIFICATION", id, "CLARIFICATION_ANSWERED", me.userId(), detail);
        events.publishEvent(new ClarificationAnswered(l.rfi().getId(), id, first));
        return staffView(l.clarification(), nameOf(l.clarification().getAskedByVendorId()));
    }

    @Transactional
    public StaffClarification unpublish(CurrentUser me, UUID id, String reason) {
        Locked l = lockFor(id);
        requireLegal(me);
        apply(l.clarification(), Action.UNPUBLISH);
        requirePublishedOrClosed(l.rfi());
        l.clarification().unpublish(clock.instant(), me.userId());
        Map<String, Object> detail = baseDetail(l.clarification());
        detail.put("reason", reason.strip());
        audit.record("CLARIFICATION", id, "CLARIFICATION_UNPUBLISHED", me.userId(), detail);
        return staffView(l.clarification(), nameOf(l.clarification().getAskedByVendorId()));
    }

    @Transactional(readOnly = true)
    public List<StaffClarification> listForStaff(UUID rfiId) {
        rfis.findById(rfiId).orElseThrow(ClarificationService::rfiNotFound);
        List<Clarification> all = clarifications.findByRfiIdOrderByAskedAtDesc(rfiId);
        Map<UUID, String> names = vendors.findAllById(
                all.stream().map(Clarification::getAskedByVendorId).distinct().toList()).stream()
                .collect(Collectors.toMap(Vendor::getId, Vendor::getLegalName, (a, b) -> a));
        return all.stream().map(c -> staffView(c, names.get(c.getAskedByVendorId()))).toList();
    }

    @Transactional(readOnly = true)
    public VendorClarifications listForVendor(CurrentUser me, UUID rfiId) {
        Vendor vendor = qualifiedVendor(me);
        Rfi rfi = rfis.findById(rfiId).orElseThrow(ClarificationService::rfiNotFound);
        if (!visibility.vendorMaySeeRfiFiles(me, rfi)) {
            throw rfiNotFound();
        }
        List<PublishedItem> published = clarifications
                .findByRfiIdAndStatusOrderByAnsweredAtDesc(rfiId, ClarificationStatus.ANSWERED).stream()
                .map(c -> new PublishedItem(c.getPublicQuestionText(), c.getAnswerText(), c.getAnsweredAt())).toList();
        List<OwnItem> mine = clarifications.findByRfiIdAndAskedByVendorIdOrderByAskedAtDesc(rfiId, vendor.getId())
                .stream().map(ClarificationService::own).toList();
        return new VendorClarifications(published, mine);
    }

    // ---- helpers

    private record Locked(Rfi rfi, Clarification clarification) {}

    /** RFI row lock first, then a fresh read of the clarification; unknown clarification is 404. */
    private Locked lockFor(UUID id) {
        UUID rfiId = clarifications.findRfiId(id).orElseThrow(ClarificationService::notFound);
        Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(ClarificationService::rfiNotFound);
        Clarification c = clarifications.findById(id).orElseThrow(ClarificationService::notFound);
        return new Locked(rfi, c);
    }

    private Vendor qualifiedVendor(CurrentUser me) {
        if (!me.has("vendor_role") || me.userId() == null) {
            throw rfiNotFound();
        }
        return vendors.findByUserId(me.userId()).filter(v -> v.getStatus() == VendorStatus.QUALIFIED)
                .orElseThrow(ClarificationService::rfiNotFound);
    }

    /**
     * Sliding window of RATE_MAX asks per RATE_WINDOW per vendor (per JVM). Every mutation of a vendor's window runs
     * inside ConcurrentHashMap.compute, so it is atomic with the removal of an emptied entry; entries of idle vendors
     * are swept at most once per window.
     */
    private boolean acquireRate(UUID vendorId, Instant now) {
        sweepIfDue(now);
        boolean[] granted = {false};
        recentAsks.compute(vendorId, (k, q) -> {
            Deque<Instant> window = q == null ? new ArrayDeque<>() : q;
            prune(window, now);
            if (window.size() < RATE_MAX) {
                window.addLast(now);
                granted[0] = true;
            }
            return window.isEmpty() ? null : window;
        });
        return granted[0];
    }

    private void releaseRate(UUID vendorId, Instant at) {
        recentAsks.computeIfPresent(vendorId, (k, q) -> {
            q.removeFirstOccurrence(at);
            return q.isEmpty() ? null : q;
        });
    }

    private static void prune(Deque<Instant> q, Instant now) {
        Instant cutoff = now.minus(RATE_WINDOW);
        while (!q.isEmpty() && !q.peekFirst().isAfter(cutoff)) {
            q.pollFirst();
        }
    }

    private void sweepIfDue(Instant now) {
        Instant last = lastSweep;
        if (last != null && !now.isBefore(last) && now.isBefore(last.plus(RATE_WINDOW))) {
            return;
        }
        lastSweep = now;
        for (UUID id : recentAsks.keySet()) {
            recentAsks.computeIfPresent(id, (k, q) -> {
                prune(q, now);
                return q.isEmpty() ? null : q;
            });
        }
    }

    /** Vendors currently tracked by the rate guard (tests). */
    int trackedVendors() { return recentAsks.size(); }

    boolean isTracked(UUID vendorId) { return recentAsks.containsKey(vendorId); }

    private String nameOf(UUID vendorId) {
        return vendors.findById(vendorId).map(Vendor::getLegalName).orElse(null);
    }

    private static void requireOwner(CurrentUser me, Rfi rfi) {
        if (!me.has("sme_role") || !rfi.getCreatedBy().equals(me.userId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the owning SME may do this");
        }
    }

    private static void requireLegal(CurrentUser me) {
        if (!me.has("legal_role")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Legal role required");
        }
    }

    private static void requirePublishedOrClosed(Rfi rfi) {
        if (rfi.getStatus() != RfiStatus.PUBLISHED && rfi.getStatus() != RfiStatus.CLOSED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The RFI is not published");
        }
    }

    private static OwnItem own(Clarification c) {
        String status = switch (c.getStatus()) {
            case OPEN -> "PENDING";
            case ANSWERED -> "ANSWERED";
            case UNPUBLISHED -> "WITHDRAWN_BY_STAFF";
        };
        return new OwnItem(c.getQuestionText(), status, c.getAskedAt());
    }

    private static StaffClarification staffView(Clarification c, String vendorName) {
        return new StaffClarification(c.getId(), c.getRfiId(), c.getAskedByVendorId(), vendorName,
                c.getQuestionText(), c.getPublicQuestionText(), c.getAnswerText(), c.getStatus(), c.getAskedAt(),
                c.getAnsweredAt(), c.getLastEditedAt(), c.getAnsweredBy(), c.getUnpublishedAt(), c.getUnpublishedBy());
    }

    private static Map<String, Object> baseDetail(Clarification c) {
        Map<String, Object> d = new HashMap<>();
        d.put("rfiId", c.getRfiId().toString());
        return d;
    }

    private static ResponseStatusException rfiNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found");
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Clarification not found");
    }
}
