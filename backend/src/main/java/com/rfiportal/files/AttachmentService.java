package com.rfiportal.files;

import com.rfiportal.audit.AuditService;
import com.rfiportal.files.AttachmentDtos.AttachmentResponse;
import com.rfiportal.files.AttachmentDtos.UploadedFile;
import com.rfiportal.response.SubmittedResponseRepository;
import com.rfiportal.rfi.Addendum;
import com.rfiportal.rfi.AddendumRepository;
import com.rfiportal.rfi.AddendumService;
import com.rfiportal.rfi.AddendumStatus;
import com.rfiportal.rfi.Rfi;
import com.rfiportal.rfi.RfiRepository;
import com.rfiportal.rfi.RfiStatus;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.DocumentStorage;
import com.rfiportal.vendor.Vendor;
import com.rfiportal.vendor.VendorRepository;
import com.rfiportal.vendor.VendorStatus;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Every upload runs: cheap permission/state pre-check, then type/size/signature checks, then the virus scan, all with no
 * locks held; only then a short transaction that re-checks under row locks, writes the file and inserts the row.
 */
@Service
public class AttachmentService {

    static final int MAX_PER_RFI = 20;
    static final int MAX_PER_RESPONSE = 10;
    static final int MAX_PER_ADDENDUM = 10;
    static final long MAX_RESPONSE_BYTES = 50L * 1024 * 1024;

    private final AttachmentRepository attachments;
    private final RfiRepository rfis;
    private final AddendumRepository addenda;
    private final VendorRepository vendors;
    private final SubmittedResponseRepository responses;
    private final DocumentStorage storage;
    private final UploadScanGate scanGate;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AttachmentService(AttachmentRepository attachments, RfiRepository rfis, AddendumRepository addenda, VendorRepository vendors,
            SubmittedResponseRepository responses, DocumentStorage storage, UploadScanGate scanGate,
            AuditService audit, TransactionTemplate tx, Clock clock) {
        this.attachments = attachments;
        this.rfis = rfis;
        this.addenda = addenda;
        this.vendors = vendors;
        this.responses = responses;
        this.storage = storage;
        this.scanGate = scanGate;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    // ---- RFI attachments (staff)

    public AttachmentResponse uploadToRfi(CurrentUser me, UUID rfiId, MultipartFile file) {
        Rfi pre = rfis.findById(rfiId).orElseThrow(AttachmentService::rfiNotFound);
        requireEditableBy(me, pre);
        AttachmentRules.Checked checked = AttachmentRules.validate(file);
        scanGate.requireClean(file);
        return tx.execute(status -> {
            Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(AttachmentService::rfiNotFound);
            requireEditableBy(me, rfi);
            if (attachments.countByOwnerTypeAndOwnerId(AttachmentOwner.RFI, rfiId) >= MAX_PER_RFI) {
                throw bad("An RFI can have at most " + MAX_PER_RFI + " attachments");
            }
            return AttachmentResponse.from(store(me, AttachmentOwner.RFI, rfiId, file, checked));
        });
    }

    @Transactional
    public void deleteFromRfi(CurrentUser me, UUID rfiId, UUID attachmentId) {
        Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(AttachmentService::rfiNotFound);
        requireEditableBy(me, rfi);
        Attachment a = attachments.findByIdAndOwnerTypeAndOwnerId(attachmentId, AttachmentOwner.RFI, rfiId)
                .orElseThrow(AttachmentService::attachmentNotFound);
        attachments.delete(a);
        Map<String, Object> detail = new HashMap<>();
        detail.put("ownerType", a.getOwnerType().name());
        detail.put("ownerId", a.getOwnerId().toString());
        detail.put("fileName", a.getOriginalName());
        audit.record("ATTACHMENT", a.getId(), "ATTACHMENT_DELETED", me.userId(), detail);
        StorageCleanup.deleteAfterCommit(storage, a.getStoragePath());
    }

    /** Staff see every RFI's list; a vendor only for an RFI they are eligible to see, otherwise 404. */
    @Transactional(readOnly = true)
    public List<AttachmentResponse> listForRfi(CurrentUser me, UUID rfiId) {
        Rfi rfi = rfis.findById(rfiId).orElseThrow(AttachmentService::rfiNotFound);
        if (!isStaff(me) && !vendorMaySeeRfiFiles(me, rfi)) {
            throw rfiNotFound();
        }
        return attachments.findByOwnerTypeAndOwnerIdOrderByCreatedAtAsc(AttachmentOwner.RFI, rfiId).stream()
                .map(AttachmentResponse::from).toList();
    }

    // ---- addendum attachments (owner SME, only while the addendum is a DRAFT)

    public AttachmentResponse uploadToAddendum(CurrentUser me, UUID addendumId, MultipartFile file) {
        UUID rfiId = addenda.findRfiId(addendumId).orElseThrow(AttachmentService::addendumNotFound);
        requireAddendumOwner(me, rfis.findById(rfiId).orElseThrow(AttachmentService::rfiNotFound));
        AttachmentRules.Checked checked = AttachmentRules.validate(file);
        scanGate.requireClean(file);
        return tx.execute(status -> {
            Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(AttachmentService::rfiNotFound); // RFI lock first
            requireAddendumOwner(me, rfi);
            Addendum a = addenda.findById(addendumId).orElseThrow(AttachmentService::addendumNotFound);
            AddendumService.apply(a, AddendumService.Action.ATTACH);
            if (attachments.countByOwnerTypeAndOwnerId(AttachmentOwner.ADDENDUM, addendumId) >= MAX_PER_ADDENDUM) {
                throw bad("An addendum can have at most " + MAX_PER_ADDENDUM + " attachments");
            }
            return AttachmentResponse.from(store(me, AttachmentOwner.ADDENDUM, addendumId, file, checked));
        });
    }

    @Transactional
    public void deleteFromAddendum(CurrentUser me, UUID addendumId, UUID attachmentId) {
        UUID rfiId = addenda.findRfiId(addendumId).orElseThrow(AttachmentService::addendumNotFound);
        Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(AttachmentService::rfiNotFound);
        requireAddendumOwner(me, rfi);
        Addendum ad = addenda.findById(addendumId).orElseThrow(AttachmentService::addendumNotFound);
        AddendumService.apply(ad, AddendumService.Action.ATTACH);
        Attachment a = attachments.findByIdAndOwnerTypeAndOwnerId(attachmentId, AttachmentOwner.ADDENDUM, addendumId)
                .orElseThrow(AttachmentService::attachmentNotFound);
        attachments.delete(a);
        Map<String, Object> detail = new HashMap<>();
        detail.put("ownerType", a.getOwnerType().name());
        detail.put("ownerId", a.getOwnerId().toString());
        detail.put("fileName", a.getOriginalName());
        audit.record("ATTACHMENT", a.getId(), "ATTACHMENT_DELETED", me.userId(), detail);
        StorageCleanup.deleteAfterCommit(storage, a.getStoragePath());
    }

    private static void requireAddendumOwner(CurrentUser me, Rfi rfi) {
        if (!me.has("sme_role") || !rfi.getCreatedBy().equals(me.userId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the owning SME may do this");
        }
    }

    // ---- vendor response attachments

    public UploadedFile uploadResponseFile(CurrentUser me, UUID rfiId, MultipartFile file) {
        qualifiedVendor(me); // unqualified or unknown vendors learn nothing
        requireOpenForResponses(rfis.findById(rfiId).orElseThrow(AttachmentService::rfiNotFound));
        AttachmentRules.Checked checked = AttachmentRules.validate(file);
        scanGate.requireClean(file);
        return tx.execute(status -> {
            // same lock order as ResponseService: vendor, then RFI
            vendors.findForUpdateByUserId(me.userId()).filter(v -> v.getStatus() == VendorStatus.QUALIFIED)
                    .orElseThrow(AttachmentService::rfiNotFound);
            Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(AttachmentService::rfiNotFound);
            requireOpenForResponses(rfi);
            if (attachments.countByOwnerTypeAndOwnerIdAndUploadedBy(AttachmentOwner.RESPONSE, rfiId,
                    me.userId()) >= MAX_PER_RESPONSE) {
                throw bad("A response can have at most " + MAX_PER_RESPONSE + " files");
            }
            if (attachments.sumSize(AttachmentOwner.RESPONSE, rfiId, me.userId()) + file.getSize()
                    > MAX_RESPONSE_BYTES) {
                throw bad("A response can have at most 50 MB of files in total");
            }
            Attachment a = store(me, AttachmentOwner.RESPONSE, rfiId, file, checked);
            return new UploadedFile(a.getId(), a.getOriginalName(), a.getSizeBytes(), a.getContentType());
        });
    }

    /**
     * Frees quota: a vendor may delete their own response file while the RFI is open, unless their currently saved
     * response still refers to it (409). Anything else is a 404, like every other existence-sensitive case.
     */
    public void deleteResponseFile(CurrentUser me, UUID rfiId, UUID fileId) {
        qualifiedVendor(me);
        requireOpenForResponses(rfis.findById(rfiId).orElseThrow(AttachmentService::rfiNotFound));
        tx.executeWithoutResult(status -> {
            Vendor vendor = vendors.findForUpdateByUserId(me.userId()).filter(v -> v.getStatus() == VendorStatus.QUALIFIED)
                    .orElseThrow(AttachmentService::rfiNotFound);
            Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(AttachmentService::rfiNotFound);
            requireOpenForResponses(rfi);
            Attachment a = attachments.findByIdAndOwnerTypeAndOwnerId(fileId, AttachmentOwner.RESPONSE, rfiId)
                    .filter(x -> x.getUploadedBy().equals(me.userId()))
                    .orElseThrow(AttachmentService::attachmentNotFound);
            String needle = "attachment:" + fileId.toString().toLowerCase(java.util.Locale.ROOT);
            // "saved response" means the draft answers OR the submitted answers
            boolean referenced = responses.findByRfiIdAndVendorId(rfiId, vendor.getId())
                    .map(r -> mentions(r.getDraftJson(), needle) || mentions(r.getSubmittedJson(), needle))
                    .orElse(false);
            if (referenced) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "This file is part of your saved response; remove it from the answer and save first");
            }
            attachments.delete(a);
            Map<String, Object> detail = new HashMap<>();
            detail.put("ownerType", a.getOwnerType().name());
            detail.put("ownerId", a.getOwnerId().toString());
            detail.put("fileName", a.getOriginalName());
            audit.record("ATTACHMENT", a.getId(), "ATTACHMENT_DELETED", me.userId(), detail);
            StorageCleanup.deleteAfterCommit(storage, a.getStoragePath());
        });
    }

    // ---- download

    public record Download(String name, String contentType, long size, InputStream stream) {}

    /** 404 (never 403) whenever the caller may not see the file, so existence is not revealed. */
    @Transactional(readOnly = true)
    public Download download(CurrentUser me, UUID attachmentId) {
        Attachment a = attachments.findById(attachmentId).orElseThrow(AttachmentService::attachmentNotFound);
        if (!canRead(me, a)) {
            throw attachmentNotFound();
        }
        try {
            return new Download(a.getOriginalName(), a.getContentType(), a.getSizeBytes(),
                    storage.load(a.getStoragePath()));
        } catch (IOException | RuntimeException e) {
            throw attachmentNotFound();
        }
    }

    private boolean canRead(CurrentUser me, Attachment a) {
        return switch (a.getOwnerType()) {
            case RFI -> isStaff(me) || rfis.findById(a.getOwnerId()).map(r -> vendorMaySeeRfiFiles(me, r)).orElse(false);
            case RESPONSE -> (isStaff(me) && responses.submittedAnswersReference(a.getOwnerId(), a.getId().toString()))
                    || (me.has("vendor_role") && a.getUploadedBy().equals(me.userId()));
            case ADDENDUM -> isStaff(me) || addenda.findById(a.getOwnerId())
                    .filter(ad -> ad.getStatus() == AddendumStatus.PUBLISHED)
                    .flatMap(ad -> rfis.findById(ad.getRfiId()))
                    .map(r -> vendorMaySeeRfiFiles(me, r)).orElse(false);
        };
    }

    // ---- helpers

    private Attachment store(CurrentUser me, AttachmentOwner type, UUID ownerId, MultipartFile file,
            AttachmentRules.Checked checked) {
        String path;
        try {
            path = storage.save("attachments/" + type + "/" + ownerId, file);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store the file");
        }
        StorageCleanup.deleteOnRollback(storage, path);
        Attachment a = attachments.saveAndFlush(new Attachment(type, ownerId, checked.name(), path,
                checked.contentType(), file.getSize(), me.userId(), clock.instant()));
        Map<String, Object> detail = new HashMap<>();
        detail.put("ownerType", type.name());
        detail.put("ownerId", ownerId.toString());
        detail.put("fileName", a.getOriginalName());
        detail.put("size", a.getSizeBytes());
        audit.record("ATTACHMENT", a.getId(), "ATTACHMENT_UPLOADED", me.userId(), detail);
        return a;
    }

    private static boolean isStaff(CurrentUser me) {
        return me.has("sme_role") || me.has("legal_role") || me.has("admin_role");
    }

    /** Owner SME or Legal, and only while the RFI is still being drafted or reviewed. */
    private static void requireEditableBy(CurrentUser me, Rfi rfi) {
        boolean legal = me.has("legal_role");
        boolean owner = me.has("sme_role") && rfi.getCreatedBy().equals(me.userId());
        if (!legal && !owner) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed to access this RFI");
        }
        if (rfi.getStatus() != RfiStatus.DRAFT && rfi.getStatus() != RfiStatus.LEGAL_REVIEW) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Attachments cannot be changed in status " + rfi.getStatus());
        }
    }

    /** A qualified vendor may see a PUBLISHED RFI, or a CLOSED one they responded to. */
    public boolean vendorMaySeeRfiFiles(CurrentUser me, Rfi rfi) {
        if (!me.has("vendor_role") || me.userId() == null) {
            return false;
        }
        Vendor v = vendors.findByUserId(me.userId()).filter(x -> x.getStatus() == VendorStatus.QUALIFIED)
                .orElse(null);
        if (v == null) {
            return false;
        }
        return rfi.getStatus() == RfiStatus.PUBLISHED
                || (rfi.getStatus() == RfiStatus.CLOSED
                        && responses.findByRfiIdAndVendorId(rfi.getId(), v.getId()).isPresent());
    }

    private Vendor qualifiedVendor(CurrentUser me) {
        return vendors.findByUserId(me.userId()).filter(v -> v.getStatus() == VendorStatus.QUALIFIED)
                .orElseThrow(AttachmentService::rfiNotFound);
    }

    private void requireOpenForResponses(Rfi rfi) {
        if (rfi.getStatus() == RfiStatus.CLOSED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This RFI is closed");
        }
        if (rfi.getStatus() != RfiStatus.PUBLISHED) {
            throw rfiNotFound();
        }
        if (rfi.getCloseAt() == null || !rfi.getCloseAt().isAfter(clock.instant())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This RFI is closed");
        }
    }

    private static boolean mentions(String json, String needle) {
        return json != null && json.toLowerCase(java.util.Locale.ROOT).contains(needle);
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }

    private static ResponseStatusException rfiNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found");
    }

    private static ResponseStatusException addendumNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Addendum not found");
    }

    private static ResponseStatusException attachmentNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found");
    }
}
