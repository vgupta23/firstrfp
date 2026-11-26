package com.rfiportal.rfi;

import com.rfiportal.audit.AuditService;
import com.rfiportal.files.Attachment;
import com.rfiportal.files.AttachmentDtos.AttachmentResponse;
import com.rfiportal.files.AttachmentOwner;
import com.rfiportal.files.AttachmentRepository;
import com.rfiportal.files.AttachmentService;
import com.rfiportal.files.StorageCleanup;
import com.rfiportal.notify.DomainEvents.AddendumPublished;
import com.rfiportal.notify.DomainEvents.AddendumReturned;
import com.rfiportal.notify.DomainEvents.AddendumSubmitted;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.DocumentStorage;
import java.time.Clock;
import java.time.Instant;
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

/**
 * Addenda of a published RFI. Every mutation takes the RFI row lock first (same order as the RFI workflow), then
 * re-reads the addendum, so numbering, state checks and the deadline check at approval are race-free.
 */
@Service
public class AddendumService {

    /** The single source of truth for addendum transitions: each action owns its allowed from-states and target. */
    public enum Action {
        EDIT(Set.of(AddendumStatus.DRAFT), AddendumStatus.DRAFT),
        DELETE(Set.of(AddendumStatus.DRAFT), AddendumStatus.DRAFT),
        ATTACH(Set.of(AddendumStatus.DRAFT), AddendumStatus.DRAFT),
        SUBMIT(Set.of(AddendumStatus.DRAFT), AddendumStatus.LEGAL_REVIEW),
        APPROVE(Set.of(AddendumStatus.LEGAL_REVIEW), AddendumStatus.PUBLISHED),
        RETURN(Set.of(AddendumStatus.LEGAL_REVIEW), AddendumStatus.DRAFT);

        final Set<AddendumStatus> from;
        final AddendumStatus to;

        Action(Set<AddendumStatus> from, AddendumStatus to) {
            this.from = from;
            this.to = to;
        }
    }

    /** Validates the action against the table, applies it and returns the real previous status (409 if invalid). */
    public static AddendumStatus apply(Addendum a, Action action) {
        AddendumStatus from = a.getStatus();
        if (!action.from.contains(from)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot " + action.name().toLowerCase(java.util.Locale.ROOT) + " an addendum in status " + from);
        }
        a.changeStatus(action.to);
        return from;
    }

    public record AddendumResponse(UUID id, UUID rfiId, int number, String title, String body, Instant newCloseAt,
            AddendumStatus status, UUID createdBy, String returnComment, Instant createdAt, Instant submittedAt,
            Instant publishedAt, UUID publishedBy, List<AttachmentResponse> attachments) {}

    /** What a vendor sees: published content only, no workflow internals. */
    public record VendorAddendumResponse(int number, String title, String body, Instant newCloseAt, Instant publishedAt,
            List<AttachmentResponse> attachments) {}

    private final AddendumRepository addenda;
    private final RfiRepository rfis;
    private final RfiWorkflowService workflow;
    private final AttachmentRepository attachments;
    private final AttachmentService attachmentService;
    private final DocumentStorage storage;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public AddendumService(AddendumRepository addenda, RfiRepository rfis, RfiWorkflowService workflow,
            AttachmentRepository attachments, AttachmentService attachmentService, DocumentStorage storage,
            AuditService audit, ApplicationEventPublisher events, Clock clock) {
        this.addenda = addenda;
        this.rfis = rfis;
        this.workflow = workflow;
        this.attachments = attachments;
        this.attachmentService = attachmentService;
        this.storage = storage;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public AddendumResponse create(CurrentUser me, UUID rfiId, String title, String body, Instant newCloseAt) {
        Rfi rfi = lockRfi(rfiId);
        requireOwner(me, rfi);
        requirePublished(rfi);
        validateProposedDeadline(rfi, newCloseAt);
        Addendum a = addenda.saveAndFlush(new Addendum(rfiId, addenda.maxNumber(rfiId) + 1, title.strip(), body,
                newCloseAt, me.userId(), clock.instant()));
        Map<String, Object> detail = baseDetail(a);
        detail.put("title", a.getTitle());
        audit.record("ADDENDUM", a.getId(), "ADDENDUM_CREATED", me.userId(), detail);
        return staffView(a);
    }

    @Transactional
    public AddendumResponse update(CurrentUser me, UUID id, String title, String body, Instant newCloseAt) {
        Locked l = lockFor(id);
        requireOwner(me, l.rfi());
        apply(l.addendum(), Action.EDIT);
        requirePublished(l.rfi());
        validateProposedDeadline(l.rfi(), newCloseAt);
        l.addendum().edit(title.strip(), body, newCloseAt);
        audit.record("ADDENDUM", id, "ADDENDUM_UPDATED", me.userId(), baseDetail(l.addendum()));
        return staffView(l.addendum());
    }

    @Transactional
    public AddendumResponse submit(CurrentUser me, UUID id) {
        Locked l = lockFor(id);
        requireOwner(me, l.rfi());
        AddendumStatus from = apply(l.addendum(), Action.SUBMIT);
        requirePublished(l.rfi());
        l.addendum().setSubmittedAt(clock.instant());
        audit.record("ADDENDUM", id, "ADDENDUM_SUBMITTED", me.userId(), transition(l.addendum(), from));
        events.publishEvent(new AddendumSubmitted(l.rfi().getId(), id));
        return staffView(l.addendum());
    }

    @Transactional
    public AddendumResponse approve(CurrentUser me, UUID id) {
        Locked l = lockFor(id);
        requireLegal(me);
        Addendum a = l.addendum();
        Rfi rfi = l.rfi();
        AddendumStatus from = apply(a, Action.APPROVE);
        requirePublished(rfi);
        if (a.getNewCloseAt() != null) {
            // evaluated now, under the RFI lock, against the CURRENT deadline: it may have moved since submission
            workflow.applyExtension(rfi, me.userId(), a.getNewCloseAt(), HttpStatus.CONFLICT);
        }
        a.markPublished(clock.instant(), me.userId());
        a.setReturnComment(null);
        Map<String, Object> detail = transition(a, from);
        detail.put("newCloseAt", a.getNewCloseAt() == null ? null : a.getNewCloseAt().toString());
        audit.record("ADDENDUM", id, "ADDENDUM_APPROVED", me.userId(), detail);
        events.publishEvent(new AddendumPublished(rfi.getId(), id));
        return staffView(a);
    }

    @Transactional
    public AddendumResponse returnToDraft(CurrentUser me, UUID id, String comment) {
        Locked l = lockFor(id);
        requireLegal(me);
        if (comment == null || comment.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A comment is required");
        }
        AddendumStatus from = apply(l.addendum(), Action.RETURN);
        l.addendum().setReturnComment(comment.strip());
        Map<String, Object> detail = transition(l.addendum(), from);
        detail.put("comment", comment.strip());
        audit.record("ADDENDUM", id, "ADDENDUM_RETURNED", me.userId(), detail);
        events.publishEvent(new AddendumReturned(l.rfi().getId(), id));
        return staffView(l.addendum());
    }

    @Transactional
    public void delete(CurrentUser me, UUID id) {
        Locked l = lockFor(id);
        requireOwner(me, l.rfi());
        Addendum a = l.addendum();
        apply(a, Action.DELETE);
        List<Attachment> files = attachments.findByOwnerTypeAndOwnerIdOrderByCreatedAtAsc(AttachmentOwner.ADDENDUM, id);
        for (Attachment f : files) {
            attachments.delete(f);
            Map<String, Object> fd = new HashMap<>();
            fd.put("ownerType", f.getOwnerType().name());
            fd.put("ownerId", id.toString());
            fd.put("fileName", f.getOriginalName());
            audit.record("ATTACHMENT", f.getId(), "ATTACHMENT_DELETED", me.userId(), fd);
            StorageCleanup.deleteAfterCommit(storage, f.getStoragePath());
        }
        Map<String, Object> detail = baseDetail(a);
        detail.put("attachmentsRemoved", files.size());
        addenda.delete(a);
        audit.record("ADDENDUM", id, "ADDENDUM_DELETED", me.userId(), detail);
    }

    /** Staff: every addendum with every field. Qualified vendors: published ones only. Anyone else: 404. */
    @Transactional(readOnly = true)
    public List<?> list(CurrentUser me, UUID rfiId) {
        Rfi rfi = rfis.findById(rfiId).orElseThrow(AddendumService::rfiNotFound);
        if (isStaff(me)) {
            return addenda.findByRfiIdOrderByNumberAsc(rfiId).stream().map(this::staffView).toList();
        }
        if (!attachmentService.vendorMaySeeRfiFiles(me, rfi)) {
            throw rfiNotFound();
        }
        return addenda.findByRfiIdAndStatusOrderByNumberAsc(rfiId, AddendumStatus.PUBLISHED).stream()
                .map(a -> new VendorAddendumResponse(a.getNumber(), a.getTitle(), a.getBody(), a.getNewCloseAt(),
                        a.getPublishedAt(), files(a.getId())))
                .toList();
    }

    // ---- helpers

    private record Locked(Rfi rfi, Addendum addendum) {}

    /** RFI row lock first, then a fresh read of the addendum; unknown addendum is 404. */
    private Locked lockFor(UUID addendumId) {
        UUID rfiId = addenda.findRfiId(addendumId).orElseThrow(AddendumService::addendumNotFound);
        Rfi rfi = lockRfi(rfiId);
        Addendum a = addenda.findById(addendumId).orElseThrow(AddendumService::addendumNotFound);
        return new Locked(rfi, a);
    }

    private Rfi lockRfi(UUID rfiId) {
        return rfis.findForUpdate(rfiId).orElseThrow(AddendumService::rfiNotFound);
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

    private static void requirePublished(Rfi rfi) {
        if (rfi.getStatus() != RfiStatus.PUBLISHED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "RFI is no longer open");
        }
    }

    /** Early feedback at authoring time; the binding check happens again at approval. */
    private void validateProposedDeadline(Rfi rfi, Instant newCloseAt) {
        if (newCloseAt == null) {
            return;
        }
        if (!newCloseAt.isAfter(clock.instant())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The deadline must be in the future");
        }
        if (rfi.getCloseAt() != null && !newCloseAt.isAfter(rfi.getCloseAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The new deadline must be later than the current one");
        }
    }

    private static boolean isStaff(CurrentUser me) {
        return me.has("sme_role") || me.has("legal_role") || me.has("admin_role");
    }

    private AddendumResponse staffView(Addendum a) {
        return new AddendumResponse(a.getId(), a.getRfiId(), a.getNumber(), a.getTitle(), a.getBody(),
                a.getNewCloseAt(), a.getStatus(), a.getCreatedBy(), a.getReturnComment(), a.getCreatedAt(),
                a.getSubmittedAt(), a.getPublishedAt(), a.getPublishedBy(), files(a.getId()));
    }

    private List<AttachmentResponse> files(UUID addendumId) {
        return attachments.findByOwnerTypeAndOwnerIdOrderByCreatedAtAsc(AttachmentOwner.ADDENDUM, addendumId).stream()
                .map(AttachmentResponse::from).toList();
    }

    private static Map<String, Object> baseDetail(Addendum a) {
        Map<String, Object> d = new HashMap<>();
        d.put("rfiId", a.getRfiId().toString());
        d.put("number", a.getNumber());
        return d;
    }

    private static Map<String, Object> transition(Addendum a, AddendumStatus from) {
        Map<String, Object> d = baseDetail(a);
        d.put("from", from.name());
        d.put("to", a.getStatus().name());
        return d;
    }

    private static ResponseStatusException rfiNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found");
    }

    private static ResponseStatusException addendumNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Addendum not found");
    }
}
