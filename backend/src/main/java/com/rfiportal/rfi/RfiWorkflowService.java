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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RfiWorkflowService {

    /** The single source of truth for legal status transitions. */
    static final Map<RfiStatus, Set<RfiStatus>> TRANSITIONS = Map.of(
            RfiStatus.DRAFT, Set.of(RfiStatus.LEGAL_REVIEW),
            RfiStatus.LEGAL_REVIEW, Set.of(RfiStatus.APPROVED, RfiStatus.DRAFT),
            RfiStatus.APPROVED, Set.of(RfiStatus.PUBLISHED, RfiStatus.LEGAL_REVIEW),
            RfiStatus.PUBLISHED, Set.of(RfiStatus.CLOSED),
            RfiStatus.CLOSED, Set.of());

    private final RfiRepository rfis;
    private final RfiVersionRepository versions;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final VendorQualification vendors;
    private final ObjectMapper mapper;
    private final Clock clock;

    public RfiWorkflowService(RfiRepository rfis, RfiVersionRepository versions, AuditService audit,
            ApplicationEventPublisher events, VendorQualification vendors, ObjectMapper mapper, Clock clock) {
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
        move(rfi, RfiStatus.LEGAL_REVIEW);
        if (countQuestions(parse(rfi.getSurveyJson())) == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Survey must contain at least one question");
        }
        audit(me, rfi, "RFI_SUBMITTED", RfiStatus.DRAFT, Map.of());
        events.publishEvent(new RfiSubmitted(id));
        return rfi;
    }

    @Transactional
    public Rfi approve(CurrentUser me, UUID id) {
        Rfi rfi = lock(id);
        requireLegal(me);
        RfiStatus from = rfi.getStatus();
        move(rfi, RfiStatus.APPROVED);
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
        RfiStatus from = rfi.getStatus();
        move(rfi, RfiStatus.DRAFT);
        rfi.setLastReturnComment(comment.strip());
        audit(me, rfi, "RFI_RETURNED", from, Map.of("comment", comment.strip()));
        events.publishEvent(new RfiReturned(id));
        return rfi;
    }

    @Transactional
    public Rfi publish(CurrentUser me, UUID id) {
        Rfi rfi = lock(id);
        requireOwner(me, rfi);
        RfiStatus from = rfi.getStatus();
        move(rfi, RfiStatus.PUBLISHED);
        audit(me, rfi, "RFI_PUBLISHED", from, Map.of());
        events.publishEvent(new RfiPublished(id));
        return rfi;
    }

    @Transactional
    public Rfi close(CurrentUser me, UUID id) {
        Rfi rfi = lock(id);
        requireOwner(me, rfi);
        RfiStatus from = rfi.getStatus();
        move(rfi, RfiStatus.CLOSED);
        audit(me, rfi, "RFI_CLOSED", from, Map.of());
        events.publishEvent(new RfiClosed(id));
        return rfi;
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
    public List<AuditLog> history(CurrentUser me, UUID id) {
        Rfi rfi = get(id);
        boolean owner = me.has("sme_role") && rfi.getCreatedBy().equals(me.userId());
        if (!owner && !me.has("legal_role") && !me.has("admin_role")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed to view this history");
        }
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

    private static void move(Rfi rfi, RfiStatus to) {
        if (!TRANSITIONS.getOrDefault(rfi.getStatus(), Set.of()).contains(to)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot move RFI from " + rfi.getStatus() + " to " + to);
        }
        rfi.changeStatus(to);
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
