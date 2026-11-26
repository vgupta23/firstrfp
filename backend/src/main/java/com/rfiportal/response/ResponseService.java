package com.rfiportal.response;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.audit.AuditService;
import com.rfiportal.common.JsonInput;
import com.rfiportal.files.AttachmentOwner;
import com.rfiportal.files.AttachmentRepository;
import com.rfiportal.notify.DomainEvents.ResponseSubmitted;
import com.rfiportal.response.ResponseDtos.OwnResponse;
import com.rfiportal.response.ResponseDtos.OwnResponseDetail;
import com.rfiportal.response.ResponseDtos.ResponseSummary;
import com.rfiportal.response.ResponseDtos.StaffResponse;
import com.rfiportal.rfi.Rfi;
import com.rfiportal.rfi.RfiRepository;
import com.rfiportal.rfi.RfiStatus;
import com.rfiportal.rfi.RfiVersion;
import com.rfiportal.rfi.RfiVersionRepository;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.Vendor;
import com.rfiportal.vendor.VendorRepository;
import com.rfiportal.vendor.VendorStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ResponseService {

    static final int MAX_ANSWERS_BYTES = 1024 * 1024;
    private static final com.fasterxml.jackson.databind.ObjectMapper STORED = new com.fasterxml.jackson.databind.ObjectMapper();

    private final SubmittedResponseRepository responses;
    private final RfiRepository rfis;
    private final RfiVersionRepository versions;
    private final VendorRepository vendors;
    private final AttachmentRepository attachments;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public ResponseService(SubmittedResponseRepository responses, RfiRepository rfis, RfiVersionRepository versions,
            VendorRepository vendors, AttachmentRepository attachments, AuditService audit,
            ApplicationEventPublisher events, Clock clock) {
        this.attachments = attachments;
        this.responses = responses;
        this.rfis = rfis;
        this.versions = versions;
        this.vendors = vendors;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Saves the caller's DRAFT. The vendor row is locked first, so concurrent first saves from the same vendor
     * serialise and exactly one row is created; the RFI row is then locked so a write cannot slip in after a
     * concurrent close. A SUBMITTED response stays SUBMITTED (staff keep seeing the last submitted version); a
     * WITHDRAWN one becomes a DRAFT again. No event: staff and vendor are only notified on submit.
     */
    @Transactional
    public OwnResponse saveDraft(CurrentUser me, UUID rfiId, String answersJson) {
        Vendor vendor = qualifiedVendorForUpdate(me);
        String normalised = parseAnswers(answersJson);
        Rfi rfi = lockOpenRfi(rfiId);
        SubmittedResponse r = storeDraft(me, vendor, rfi, normalised);
        return OwnResponse.from(r, differs(r));
    }

    /**
     * Publishes the draft (an optional body is saved as the draft first). Requires every unconditionally required
     * question to be answered. Submitting again simply re-stamps submittedAt and sends another confirmation email
     * (double submit is harmless); only the first submission also notifies the RFI creator.
     */
    @Transactional
    public OwnResponse submit(CurrentUser me, UUID rfiId, String answersJson) {
        Vendor vendor = qualifiedVendorForUpdate(me);
        String normalised = answersJson == null ? null : parseAnswers(answersJson);
        Rfi rfi = lockOpenRfi(rfiId);
        SubmittedResponse r;
        if (normalised != null) {
            r = storeDraft(me, vendor, rfi, normalised);
        } else {
            r = responses.findByRfiIdAndVendorId(rfiId, vendor.getId()).orElse(null);
            if (r == null || r.getDraftJson() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There is no response to submit yet");
            }
        }
        RfiVersion version = versions.findById(r.getVersionId()).orElseThrow(ResponseService::rfiNotFound);
        List<String> missing = RequiredAnswers.missing(version.getSurveyJson(), parseStored(r.getDraftJson()));
        if (!missing.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, RequiredAnswers.message(missing));
        }
        boolean first = r.getSubmittedAt() == null;
        r.submit(clock.instant());
        audit.record("RFI_RESPONSE", r.getId(), "RESPONSE_SUBMITTED", me.userId(),
                Map.of("rfiId", rfiId.toString(), "vendorId", vendor.getId().toString(), "firstSubmission", first));
        events.publishEvent(new ResponseSubmitted(rfiId, vendor.getId(), first));
        return OwnResponse.from(r, false);
    }

    /** Hides a SUBMITTED response from staff (the submitted version is kept for audit); no email. Re-submit is possible while open. */
    @Transactional
    public OwnResponse withdraw(CurrentUser me, UUID rfiId) {
        Vendor vendor = qualifiedVendorForUpdate(me);
        lockOpenRfi(rfiId);
        SubmittedResponse r = responses.findByRfiIdAndVendorId(rfiId, vendor.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No response"));
        if (r.getStatus() != ResponseStatus.SUBMITTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only a submitted response can be withdrawn");
        }
        r.withdraw(clock.instant());
        audit.record("RFI_RESPONSE", r.getId(), "RESPONSE_WITHDRAWN", me.userId(),
                Map.of("rfiId", rfiId.toString(), "vendorId", vendor.getId().toString()));
        return OwnResponse.from(r, differs(r));
    }

    /** Locks the RFI and requires it PUBLISHED with closeAt strictly in the future per the clock (exact deadline). */
    private Rfi lockOpenRfi(UUID rfiId) {
        Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(ResponseService::rfiNotFound);
        if (rfi.getStatus() == RfiStatus.CLOSED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This RFI is closed");
        }
        if (rfi.getStatus() != RfiStatus.PUBLISHED) {
            throw rfiNotFound();
        }
        if (rfi.getCloseAt() == null || !rfi.getCloseAt().isAfter(clock.instant())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The response deadline has passed");
        }
        return rfi;
    }

    private SubmittedResponse storeDraft(CurrentUser me, Vendor vendor, Rfi rfi, String normalised) {
        UUID rfiId = rfi.getId();
        requireOwnFileReferences(normalised, rfiId, me.userId());
        Instant now = clock.instant();
        SubmittedResponse existing = responses.findByRfiIdAndVendorId(rfiId, vendor.getId()).orElse(null);
        if (existing != null) {
            existing.saveDraft(normalised, now);
            audit.record("RFI_RESPONSE", existing.getId(), "RESPONSE_UPDATED", me.userId(),
                    Map.of("rfiId", rfiId.toString(), "vendorId", vendor.getId().toString()));
            return existing;
        }
        UUID versionId = versions.findFirstByRfiIdOrderByVersionNoDesc(rfiId).map(RfiVersion::getId)
                .orElseThrow(ResponseService::rfiNotFound);
        SubmittedResponse created = responses
                .saveAndFlush(new SubmittedResponse(rfiId, versionId, vendor.getId(), normalised, now));
        audit.record("RFI_RESPONSE", created.getId(), "RESPONSE_DRAFT_SAVED", me.userId(),
                Map.of("rfiId", rfiId.toString(), "vendorId", vendor.getId().toString()));
        return created;
    }

    private static String parseAnswers(String answersJson) {
        JsonNode answers = JsonInput.parseObject(answersJson, MAX_ANSWERS_BYTES, "answersJson");
        requireFileShapesAreReferences(answers);
        return answers.toString();
    }

    private static JsonNode parseStored(String json) {
        try {
            return STORED.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("Stored answers are not valid JSON");
        }
    }

    /** True when the draft differs from the submitted version (order of keys is irrelevant). */
    private static boolean differs(SubmittedResponse r) {
        if (r.getSubmittedJson() == null || r.getDraftJson() == null) {
            return false;
        }
        return !parseStored(r.getDraftJson()).equals(parseStored(r.getSubmittedJson()));
    }

    @Transactional(readOnly = true)
    public OwnResponse getOwn(CurrentUser me, UUID rfiId) {
        Vendor vendor = vendors.findByUserId(me.userId()).filter(v -> v.getStatus() == VendorStatus.QUALIFIED)
                .orElseThrow(ResponseService::rfiNotFound);
        return responses.findByRfiIdAndVendorId(rfiId, vendor.getId()).map(r -> OwnResponse.from(r, differs(r)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No response"));
    }

    /** The caller's own response with the frozen version it answered; any vendor status; 404 otherwise. */
    @Transactional(readOnly = true)
    public OwnResponseDetail getOwnDetail(CurrentUser me, UUID rfiId) {
        Vendor vendor = vendors.findByUserId(me.userId()).orElseThrow(ResponseService::rfiNotFound);
        SubmittedResponse r = responses.findByRfiIdAndVendorId(rfiId, vendor.getId())
                .orElseThrow(ResponseService::rfiNotFound);
        Rfi rfi = rfis.findById(rfiId).orElseThrow(ResponseService::rfiNotFound);
        RfiVersion v = versions.findById(r.getVersionId()).orElseThrow(ResponseService::rfiNotFound);
        return new OwnResponseDetail(rfi.getId(), rfi.getRfiNumber(), rfi.getTitle(), rfi.getStatus(),
                rfi.getCloseAt(), v.getId(), v.getVersionNo(), v.getSurveyJson(), r.getSubmittedJson() != null ? r.getSubmittedJson() : r.getDraftJson(),
                r.getStatus(), r.getSubmittedAt(), r.getUpdatedAt());
    }

    /** The vendor's own responses for the dashboard, newest first; any vendor status. */
    @Transactional(readOnly = true)
    public List<ResponseSummary> listOwn(CurrentUser me) {
        Vendor vendor = vendors.findByUserId(me.userId()).orElse(null);
        if (vendor == null) {
            return List.of();
        }
        List<SubmittedResponse> mine = responses.findByVendorIdOrderByUpdatedAtDesc(vendor.getId());
        Map<UUID, Rfi> byId = rfis.findAllById(mine.stream().map(SubmittedResponse::getRfiId).toList()).stream()
                .collect(Collectors.toMap(Rfi::getId, Function.identity()));
        return mine.stream().filter(r -> byId.containsKey(r.getRfiId()))
                .map(r -> {
                    Rfi rfi = byId.get(r.getRfiId());
                    return new ResponseSummary(rfi.getId(), rfi.getRfiNumber(), rfi.getTitle(), rfi.getStatus(),
                            r.getStatus(), r.getSubmittedAt(), r.getUpdatedAt());
                }).toList();
    }

    /** The SUBMITTED responses to an RFI for staff, showing only the submitted version, never a draft (role checked by the controller). */
    @Transactional(readOnly = true)
    public List<StaffResponse> listForStaff(UUID rfiId) {
        if (!rfis.existsById(rfiId)) {
            throw rfiNotFound();
        }
        List<SubmittedResponse> all = responses.findByRfiIdAndStatusOrderBySubmittedAtAsc(rfiId, ResponseStatus.SUBMITTED);
        Map<UUID, String> names = vendors.findAllById(all.stream().map(SubmittedResponse::getVendorId).toList())
                .stream().collect(Collectors.toMap(Vendor::getId, Vendor::getLegalName));
        return all.stream().map(r -> StaffResponse.from(r, names.get(r.getVendorId()))).toList();
    }

    private Vendor qualifiedVendorForUpdate(CurrentUser me) {
        return vendors.findForUpdateByUserId(me.userId()).filter(v -> v.getStatus() == VendorStatus.QUALIFIED)
                .orElseThrow(ResponseService::rfiNotFound);
    }

    private static final java.util.regex.Pattern FILE_REF = java.util.regex.Pattern.compile(
            "attachment:([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})");

    /** File answers may only point (as "attachment:&lt;uuid&gt;") at files this vendor uploaded for this RFI. */
    private void requireOwnFileReferences(String normalisedAnswers, UUID rfiId, UUID userId) {
        Set<UUID> ids = new HashSet<>();
        Matcher m = FILE_REF.matcher(normalisedAnswers);
        while (m.find()) {
            ids.add(UUID.fromString(m.group(1)));
        }
        if (!ids.isEmpty() && attachments.countByIdInAndOwnerTypeAndOwnerIdAndUploadedBy(ids,
                AttachmentOwner.RESPONSE, rfiId, userId) != ids.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The response refers to a file that was not uploaded for this RFI");
        }
    }

    private static final java.util.regex.Pattern EXACT_REF = java.util.regex.Pattern.compile(
            "attachment:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** A file answer ({content} with name/type) may only carry an "attachment:&lt;uuid&gt;" reference: no data: or http URLs. */
    private static void requireFileShapesAreReferences(JsonNode node) {
        if (node.isObject()) {
            if (node.has("content") && (node.has("name") || node.has("type"))) {
                JsonNode c = node.get("content");
                if (!c.isTextual() || !EXACT_REF.matcher(c.asText()).matches()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "File answers may only refer to files uploaded for this RFI");
                }
            }
        }
        for (JsonNode child : node) {
            requireFileShapesAreReferences(child);
        }
    }

    private static ResponseStatusException rfiNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found");
    }
}
