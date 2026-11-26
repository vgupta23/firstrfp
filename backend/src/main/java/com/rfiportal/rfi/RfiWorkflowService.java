package com.rfiportal.rfi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.audit.AuditLog;
import com.rfiportal.audit.AuditService;
import com.rfiportal.notify.DomainEvents.RfiApproved;
import com.rfiportal.notify.DomainEvents.RfiClosed;
import com.rfiportal.notify.DomainEvents.RfiPublished;
import com.rfiportal.notify.DomainEvents.RfiReturned;
import com.rfiportal.notify.DomainEvents.RfiSubmitted;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.VendorQualification;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RfiWorkflowService {

    /** The single source of truth for status transitions: each action owns its allowed from-states and target. */
    enum Action {
        SUBMIT(Set.of(RfiStatus.DRAFT), RfiStatus.LEGAL_REVIEW),
        APPROVE(Set.of(RfiStatus.LEGAL_REVIEW), RfiStatus.APPROVED),
        RETURN(Set.of(RfiStatus.LEGAL_REVIEW), RfiStatus.DRAFT),
        PUBLISH(Set.of(RfiStatus.APPROVED), RfiStatus.PUBLISHED),
        CLOSE(Set.of(RfiStatus.PUBLISHED), RfiStatus.CLOSED),
        REOPEN_ON_EDIT(Set.of(RfiStatus.APPROVED), RfiStatus.LEGAL_REVIEW);

        final Set<RfiStatus> from;
        final RfiStatus to;

        Action(Set<RfiStatus> from, RfiStatus to) {
            this.from = from;
            this.to = to;
        }
    }

    /** Validates the action against the table, applies it and returns the real previous status (409 if invalid). */
    static RfiStatus apply(Rfi rfi, Action action) {
        RfiStatus from = rfi.getStatus();
        if (!action.from.contains(from)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot " + action + " an RFI in status " + from);
        }
        rfi.changeStatus(action.to);
        return from;
    }

    private final RfiRepository rfis;
    private final RfiVersionRepository versions;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final VendorQualification vendors;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final JdbcTemplate jdbc;

    public RfiWorkflowService(RfiRepository rfis, RfiVersionRepository versions, AuditService audit,
            ApplicationEventPublisher events, VendorQualification vendors, ObjectMapper mapper, Clock clock,
            JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.rfis = rfis;
        this.versions = versions;
        this.audit = audit;
        this.events = events;
        this.vendors = vendors;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional
    public Rfi submit(CurrentUser me, UUID id) {
        Rfi rfi = lock(id);
        requireOwner(me, rfi);
        RfiStatus from = apply(rfi, Action.SUBMIT);
        if (countQuestions(parse(rfi.getSurveyJson())) == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Survey must contain at least one question");
        }
        audit(me, rfi, "RFI_SUBMITTED", from, Map.of());
        events.publishEvent(new RfiSubmitted(id));
        return rfi;
    }

    @Transactional
    public Rfi approve(CurrentUser me, UUID id) {
        Rfi rfi = lock(id);
        requireLegal(me);
        RfiStatus from = apply(rfi, Action.APPROVE);
        int next = versions.findFirstByRfiIdOrderByVersionNoDesc(id).map(v -> v.getVersionNo() + 1).orElse(1);
        versions.save(new RfiVersion(id, next, rfi.getSurveyJson(), me.userId(), clock.instant()));
        rfi.setLastReturnComment(null);
        audit(me, rfi, "RFI_APPROVED", from, Map.of("versionNo", next));
        events.publishEvent(new RfiApproved(id));
        return rfi;
    }

    @Transactional
    public Rfi returnToDraft(CurrentUser me, UUID id, String comment) {
        Rfi rfi = lock(id);
        requireLegal(me);
        if (comment == null || comment.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A comment is required");
        }
        RfiStatus from = apply(rfi, Action.RETURN);
        rfi.setLastReturnComment(comment.strip());
        audit(me, rfi, "RFI_RETURNED", from, Map.of("comment", comment.strip()));
        events.publishEvent(new RfiReturned(id));
        return rfi;
    }

    @Transactional
    public Rfi publish(CurrentUser me, UUID id) {
        Rfi rfi = lock(id);
        requireOwner(me, rfi);
        RfiStatus from = apply(rfi, Action.PUBLISH);
        Instant now = clock.instant();
        if (rfi.getCloseAt() == null || !rfi.getCloseAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A response deadline in the future is required to publish");
        }
        rfi.setPublishedAt(now);
        audit(me, rfi, "RFI_PUBLISHED", from, Map.of());
        events.publishEvent(new RfiPublished(id));
        return rfi;
    }

    @Transactional
    public Rfi close(CurrentUser me, UUID id) {
        Rfi rfi = lock(id);
        requireOwner(me, rfi);
        RfiStatus from = apply(rfi, Action.CLOSE);
        rfi.setClosedAt(clock.instant());
        audit(me, rfi, "RFI_CLOSED", from, Map.of());
        events.publishEvent(new RfiClosed(id));
        return rfi;
    }

    /**
     * Auto-close by the deadline job: the same CLOSE transition as a manual close, recorded with no human actor.
     * Runs in its own transaction so one failing RFI never blocks the others. Returns false when it no longer applies.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean closeExpired(UUID id, Instant now) {
        Rfi rfi = lock(id);
        if (rfi.getStatus() != RfiStatus.PUBLISHED || rfi.getCloseAt() == null || rfi.getCloseAt().isAfter(now)) {
            return false; // closed, or extended, since the job selected it
        }
        RfiStatus from = apply(rfi, Action.CLOSE);
        rfi.setClosedAt(now);
        Map<String, Object> detail = new HashMap<>();
        detail.put("from", from.name());
        detail.put("to", rfi.getStatus().name());
        detail.put("actor", "system");
        audit.record("RFI", id, "RFI_CLOSED", null, detail);
        events.publishEvent(new RfiClosed(id));
        return true;
    }

    /** Sets the response deadline before publication. It is not part of the frozen questions, so APPROVED stays APPROVED. */
    @Transactional
    public Rfi setDeadline(CurrentUser me, UUID id, Instant closeAt) {
        Rfi rfi = lock(id);
        boolean owner = me.has("sme_role") && rfi.getCreatedBy().equals(me.userId());
        if (!owner && !me.has("legal_role")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the owning SME or Legal may set the deadline");
        }
        if (rfi.getStatus() == RfiStatus.PUBLISHED || rfi.getStatus() == RfiStatus.CLOSED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The deadline of a " + rfi.getStatus() + " RFI cannot be set");
        }
        requireFuture(closeAt);
        Instant previous = rfi.getCloseAt();
        rfi.setCloseAt(closeAt);
        audit.record("RFI", id, "RFI_DEADLINE_SET", me.userId(), fromTo(previous, closeAt));
        return rfi;
    }

    /** Moves the deadline of a published RFI later; reminders for the new window can then fire again. */
    @Transactional
    public Rfi extend(CurrentUser me, UUID id, Instant newCloseAt) {
        Rfi rfi = lock(id);
        requireOwner(me, rfi);
        if (rfi.getStatus() != RfiStatus.PUBLISHED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only a published RFI can be extended");
        }
        applyExtension(rfi, me.userId(), newCloseAt, HttpStatus.BAD_REQUEST);
        return rfi;
    }

    /**
     * The one place a published RFI's deadline moves later: strictly later than the current one and in the future
     * (else {@code invalid}), reminders cleared so the new window can remind again, audited as RFI_DEADLINE_EXTENDED.
     * The caller holds the RFI row lock and has checked who may do this.
     */
    void applyExtension(Rfi rfi, UUID actorId, Instant newCloseAt, HttpStatus invalid) {
        if (newCloseAt == null || !newCloseAt.isAfter(clock.instant())) {
            throw new ResponseStatusException(invalid, "The deadline must be in the future");
        }
        Instant previous = rfi.getCloseAt();
        if (previous != null && !newCloseAt.isAfter(previous)) {
            throw new ResponseStatusException(invalid, "The new deadline must be later than the current one");
        }
        rfi.setCloseAt(newCloseAt);
        jdbc.update("delete from reminder_log where rfi_id = ?", rfi.getId());
        audit.record("RFI", rfi.getId(), "RFI_DEADLINE_EXTENDED", actorId, fromTo(previous, newCloseAt));
    }

    private void requireFuture(Instant closeAt) {
        if (closeAt == null || !closeAt.isAfter(clock.instant())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The deadline must be in the future");
        }
    }

    private static Map<String, Object> fromTo(Instant from, Instant to) {
        Map<String, Object> detail = new HashMap<>();
        detail.put("from", from == null ? null : from.toString());
        detail.put("to", to.toString());
        return detail;
    }

    @Transactional(readOnly = true)
    public List<Rfi> list(String scope) {
        return switch (scope == null ? "active" : scope) {
            case "active" -> rfis.findByStatusNotOrderByCreatedAtDesc(RfiStatus.CLOSED);
            case "history" -> rfis.findByStatusOrderByCreatedAtDesc(RfiStatus.CLOSED);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scope must be active or history");
        };
    }

    @Transactional(readOnly = true)
    public Rfi get(UUID id) {
        return rfis.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found"));
    }

    @Transactional(readOnly = true)
    public List<RfiVersion> versions(UUID id) {
        get(id);
        return versions.findByRfiIdOrderByVersionNoAsc(id);
    }

    @Transactional(readOnly = true)
    public List<AuditLog> history(CurrentUser me, UUID id) {
        get(id);
        return audit.history("RFI", id);
    }

    @Transactional(readOnly = true)
    public List<VendorRfiResponse> vendorList(CurrentUser me) {
        if (!vendors.isQualified(me.userId())) {
            return List.of();
        }
        return rfis.findByStatusOrderByCreatedAtDesc(RfiStatus.PUBLISHED).stream()
                .map(r -> versions.findFirstByRfiIdOrderByVersionNoDesc(r.getId()).map(v -> VendorRfiResponse.of(r, v)))
                .flatMap(java.util.Optional::stream)
                .toList();
    }

    @Transactional(readOnly = true)
    public VendorRfiResponse vendorGet(CurrentUser me, UUID id) {
        ResponseStatusException nf = new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found");
        if (!vendors.isQualified(me.userId())) {
            throw nf;
        }
        Rfi rfi = rfis.findById(id).filter(r -> r.getStatus() == RfiStatus.PUBLISHED).orElseThrow(() -> nf);
        RfiVersion v = versions.findFirstByRfiIdOrderByVersionNoDesc(id).orElseThrow(() -> nf);
        return VendorRfiResponse.of(rfi, v);
    }

    private Rfi lock(UUID id) {
        return rfis.findForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found"));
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

    private void audit(CurrentUser me, Rfi rfi, String action, RfiStatus from, Map<String, Object> extra) {
        Map<String, Object> detail = new HashMap<>(extra);
        detail.put("from", from.name());
        detail.put("to", rfi.getStatus().name());
        audit.record("RFI", rfi.getId(), action, me.userId(), detail);
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Stored survey is not valid JSON");
        }
    }

    /** Counts question elements (not empty containers) across pages, root elements and nested/template elements. */
    static int countQuestions(JsonNode survey) {
        return countIn(survey.get("pages")) + countIn(survey.get("elements"));
    }

    private static int countIn(JsonNode elements) {
        if (elements == null || !elements.isArray()) {
            return 0;
        }
        int n = 0;
        for (JsonNode e : elements) {
            int nested = countIn(e.get("elements")) + countIn(e.get("templateElements"));
            if (nested > 0) {
                n += nested;
            } else if (e.has("type") && !Set.of("panel", "paneldynamic").contains(e.path("type").asText())) {
                n++;
            }
        }
        return n;
    }
}
