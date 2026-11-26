package com.rfiportal.vendor;

import com.rfiportal.audit.AuditService;
import com.rfiportal.files.StorageCleanup;
import com.rfiportal.files.UploadScanGate;
import com.rfiportal.notify.DomainEvents.VendorQualified;
import com.rfiportal.notify.DomainEvents.VendorRejected;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.VendorDtos.DocumentResponse;
import com.rfiportal.vendor.VendorDtos.ProfileUpdate;
import com.rfiportal.vendor.VendorDtos.VendorResponse;
import com.rfiportal.vendor.VendorDtos.VendorSummary;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VendorService implements VendorQualification {

    static final long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

    /** The single source of truth for vendor status transitions; a null target leaves the status unchanged. */
    enum Action {
        UPDATE_PROFILE(EnumSet.of(VendorStatus.REGISTERED, VendorStatus.DOCS_SUBMITTED, VendorStatus.REJECTED), null),
        DOCS_COMPLETE(EnumSet.of(VendorStatus.REGISTERED, VendorStatus.REJECTED), VendorStatus.DOCS_SUBMITTED),
        QUALIFY(EnumSet.of(VendorStatus.DOCS_SUBMITTED, VendorStatus.REJECTED, VendorStatus.QUALIFIED),
                VendorStatus.QUALIFIED),
        REJECT(EnumSet.of(VendorStatus.DOCS_SUBMITTED, VendorStatus.QUALIFIED), VendorStatus.REJECTED),
        PREVET(EnumSet.allOf(VendorStatus.class), VendorStatus.QUALIFIED);

        final Set<VendorStatus> from;
        final VendorStatus to;

        Action(Set<VendorStatus> from, VendorStatus to) {
            this.from = from;
            this.to = to;
        }
    }

    /** Validates the action, applies it and returns the real previous status (409 if invalid). */
    static VendorStatus apply(Vendor v, Action action, String note, java.time.Instant now) {
        VendorStatus from = v.getStatus();
        if (!action.from.contains(from)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot " + action + " a vendor in status " + from);
        }
        if (action.to != null) {
            v.changeStatus(action.to, note, now);
        } else {
            v.touch(now);
        }
        return from;
    }

    private final VendorRepository vendors;
    private final VendorDocumentRepository documents;
    private final DocumentStorage storage;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final UploadScanGate scanGate;
    private final TransactionTemplate tx;

    public VendorService(VendorRepository vendors, VendorDocumentRepository documents, DocumentStorage storage,
            AuditService audit, ApplicationEventPublisher events, Clock clock, UploadScanGate scanGate,
            TransactionTemplate tx) {
        this.scanGate = scanGate;
        this.tx = tx;
        this.vendors = vendors;
        this.documents = documents;
        this.storage = storage;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isQualified(UUID userId) {
        return userId != null && vendors.existsByUserIdAndStatus(userId, VendorStatus.QUALIFIED);
    }

    // ---- vendor self-service

    @Transactional(readOnly = true)
    public VendorResponse profile(CurrentUser me) {
        Vendor v = vendors.findByUserId(me.userId()).orElseThrow(VendorService::vendorNotFound);
        return respond(v);
    }

    @Transactional
    public VendorResponse updateProfile(CurrentUser me, ProfileUpdate u) {
        Vendor v = vendors.findForUpdateByUserId(me.userId()).orElseThrow(VendorService::vendorNotFound);
        VendorStatus from = apply(v, Action.UPDATE_PROFILE, v.getDecisionNote(), clock.instant());
        v.setLegalName(u.legalName().trim());
        v.setCompanyDetails(u.dba(), u.entityType(), u.duns(), u.yearEstablished(), u.employeeRange(), u.naics(),
                u.website());
        v.setCompetentAuthority(u.competentAuthority().firstName(), u.competentAuthority().lastName(),
                u.competentAuthority().title(), u.competentAuthority().phone());
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("registeredAddress", u.registeredAddress());
        if (u.mailingAddress() != null) {
            profile.put("mailingAddress", u.mailingAddress());
        }
        v.setProfile(profile);
        v.getOwners().clear();
        u.owners().forEach(o -> v.getOwners().add(new Owner(o.name(), o.title(), o.ownershipPercent())));
        audit.record("VENDOR", v.getId(), "VENDOR_PROFILE_UPDATED", me.userId(), Map.of("status", from.name()));
        return respond(v);
    }

    /** Validates and scans the file first (no locks held), then stores it and the row in one transaction. */
    public DocumentResponse uploadDocument(CurrentUser me, DocumentType type, MultipartFile file) {
        vendors.findByUserId(me.userId()).orElseThrow(VendorService::vendorNotFound); // cheap precheck, no lock
        String contentType = DocumentValidator.validate(file, MAX_UPLOAD_BYTES);
        String name = DocumentValidator.sanitizeName(file.getOriginalFilename());
        scanGate.requireClean(file);
        return tx.execute(status -> persistDocument(me, type, file, contentType, name));
    }

    private DocumentResponse persistDocument(CurrentUser me, DocumentType type, MultipartFile file,
            String contentType, String name) {
        Vendor v = vendors.findForUpdateByUserId(me.userId()).orElseThrow(VendorService::vendorNotFound);
        String path;
        try {
            path = storage.save(v.getId(), file);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store the document");
        }
        StorageCleanup.deleteOnRollback(storage, path);
        VendorDocument doc = documents.saveAndFlush(
                new VendorDocument(v.getId(), type, name, path, contentType, file.getSize(), clock.instant()));
        if (documents.existsByVendorIdAndDocType(v.getId(), DocumentType.NDA)
                && documents.existsByVendorIdAndDocType(v.getId(), DocumentType.CREDIT_CHECK)
                && Action.DOCS_COMPLETE.from.contains(v.getStatus())) {
            VendorStatus from = apply(v, Action.DOCS_COMPLETE, null, clock.instant());
            audit.record("VENDOR", v.getId(), "VENDOR_DOCS_SUBMITTED", me.userId(),
                    Map.of("from", from.name(), "to", v.getStatus().name()));
        }
        return new DocumentResponse(doc.getId(), doc.getDocType(), doc.getFileName(), doc.getContentType(),
                doc.getSizeBytes(), doc.getUploadedAt(), true);
    }

    public record Download(String fileName, String contentType, long size, InputStream stream) {}

    /** The vendor's own document only; anything else is a 404. */
    @Transactional(readOnly = true)
    public Download downloadOwn(CurrentUser me, UUID docId) {
        Vendor v = vendors.findByUserId(me.userId()).orElseThrow(VendorService::documentNotFound);
        return open(documents.findByIdAndVendorId(docId, v.getId()).orElseThrow(VendorService::documentNotFound));
    }

    // ---- staff

    @Transactional(readOnly = true)
    public List<VendorSummary> list(VendorStatus status) {
        List<Vendor> found = status == null ? vendors.findAllByOrderByCreatedAtDesc()
                : vendors.findByStatusOrderByCreatedAtDesc(status);
        return found.stream().map(VendorSummary::from).toList();
    }

    @Transactional(readOnly = true)
    public VendorResponse detail(UUID vendorId) {
        return respond(vendors.findById(vendorId).orElseThrow(VendorService::vendorNotFound));
    }

    @Transactional(readOnly = true)
    public Download downloadForStaff(UUID vendorId, UUID docId) {
        return open(documents.findByIdAndVendorId(docId, vendorId).orElseThrow(VendorService::documentNotFound));
    }

    @Transactional
    public VendorResponse qualify(CurrentUser me, UUID vendorId, String note) {
        requireLegal(me);
        return decide(me, vendorId, Action.QUALIFY, "VENDOR_QUALIFIED", clean(note));
    }

    @Transactional
    public VendorResponse reject(CurrentUser me, UUID vendorId, String note) {
        requireLegal(me);
        if (note == null || note.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A note is required");
        }
        return decide(me, vendorId, Action.REJECT, "VENDOR_REJECTED", note.strip());
    }

    @Transactional
    public VendorResponse markPreVetted(CurrentUser me, UUID vendorId) {
        if (!me.has("legal_role") && !me.has("admin_role")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Legal or admin role required");
        }
        return decide(me, vendorId, Action.PREVET, "VENDOR_PREVETTED", null);
    }

    private VendorResponse decide(CurrentUser me, UUID vendorId, Action action, String auditAction, String note) {
        Vendor v = vendors.findForUpdate(vendorId).orElseThrow(VendorService::vendorNotFound);
        VendorStatus from = apply(v, action, note, clock.instant());
        Map<String, Object> detail = new HashMap<>();
        detail.put("from", from.name());
        detail.put("to", v.getStatus().name());
        if (note != null) {
            detail.put("note", note);
        }
        audit.record("VENDOR", vendorId, auditAction, me.userId(), detail);
        if (from != v.getStatus()) {
            events.publishEvent(v.getStatus() == VendorStatus.REJECTED ? new VendorRejected(vendorId)
                    : new VendorQualified(vendorId));
        }
        return respond(v);
    }

    // ---- helpers

    private VendorResponse respond(Vendor v) {
        return VendorResponse.from(v, documents.findByVendorIdOrderByUploadedAtDesc(v.getId()));
    }

    private Download open(VendorDocument d) {
        try {
            return new Download(d.getFileName(), d.getContentType(), d.getSizeBytes() == null ? -1 : d.getSizeBytes(),
                    storage.load(d.getStoragePath()));
        } catch (IOException | RuntimeException e) {
            throw documentNotFound();
        }
    }

    private static String clean(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }

    private static void requireLegal(CurrentUser me) {
        if (!me.has("legal_role")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Legal role required");
        }
    }

    private static ResponseStatusException vendorNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Vendor not found");
    }

    private static ResponseStatusException documentNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found");
    }
}
