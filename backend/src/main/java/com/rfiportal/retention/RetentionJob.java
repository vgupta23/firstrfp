package com.rfiportal.retention;

import com.rfiportal.audit.AuditService;
import com.rfiportal.files.StorageCleanup;
import com.rfiportal.vendor.DocumentStorage;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Daily data retention. (1) Documents and response attachments of vendors REJECTED longer than
 * rfi.retention.rejected-vendor-documents-years are deleted (rows at once, files after commit). (2) Closed RFIs (and their responses) older
 * than rfi.retention.closed-rfi-years are only flagged purge_eligible; v1 never deletes them. (3) RESPONSE attachments
 * older than rfi.retention.orphan-attachment-days that no draft or submitted answer of the uploader's response
 * mentions ("attachment:&lt;id&gt;") are swept. Like the other jobs: one Postgres advisory transaction lock keeps
 * instances from overlapping, every item runs in its own transaction so one failure cannot block the rest, and a
 * second run finds nothing to do. Time comes from the Clock passed in; logs carry ids and exception class names only.
 */
@Component
public class RetentionJob {

    /** Constant key of the Postgres advisory lock that serialises this job across instances. */
    public static final long LOCK_KEY = 7_154_004L;

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final JdbcTemplate jdbc;
    private final DocumentStorage storage;
    private final AuditService audit;
    private final Clock clock;
    private final TransactionTemplate outer;
    private final TransactionTemplate perItem;
    private final int rejectedVendorYears;
    private final int closedRfiYears;
    private final int orphanDays;

    public RetentionJob(JdbcTemplate jdbc, DocumentStorage storage, AuditService audit, Clock clock,
            PlatformTransactionManager tm,
            @Value("${rfi.retention.rejected-vendor-documents-years:2}") int rejectedVendorYears,
            @Value("${rfi.retention.closed-rfi-years:7}") int closedRfiYears,
            @Value("${rfi.retention.orphan-attachment-days:30}") int orphanDays) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.audit = audit;
        this.clock = clock;
        this.outer = new TransactionTemplate(tm);
        this.perItem = new TransactionTemplate(tm);
        this.perItem.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.rejectedVendorYears = rejectedVendorYears;
        this.closedRfiYears = closedRfiYears;
        this.orphanDays = orphanDays;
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
            purgeRejectedVendors(now);
            flagClosedRfis(now);
            sweepOrphanAttachments(now);
        });
    }

    // ---- rejected vendors

    /** True for an attachment that any response's submitted answers mention: a formal record, kept for the RFI's term. */
    private static final String SUBMITTED_RECORD = "exists (select 1 from rfi_responses r where "
            + "lower(coalesce(r.submitted_json::text, '')) like '%attachment:' || a.id::text || '%')";

    // Only files uploaded at or before the rejection belong to the rejected vetting; a vendor re-applying while still
    // REJECTED keeps what it uploads afterwards.
    private static final String REJECTED_DOCS = "d.vendor_id = v.id and d.uploaded_at <= v.rejected_at";
    private static final String REJECTED_ATTS = "a.owner_type = 'RESPONSE' and a.uploaded_by = v.user_id "
            + "and a.created_at <= v.rejected_at and not " + SUBMITTED_RECORD;

    private void purgeRejectedVendors(Instant now) {
        Instant cutoff = now.atZone(ZoneOffset.UTC).minusYears(rejectedVendorYears).toInstant();
        List<UUID> vendors = jdbc.queryForList(
                "select v.id from vendors v where v.status = 'REJECTED' and v.rejected_at <= ? and ("
                        + "exists (select 1 from vendor_documents d where " + REJECTED_DOCS + ") or "
                        + "exists (select 1 from attachments a where " + REJECTED_ATTS + ")) "
                        + "order by v.rejected_at",
                UUID.class, Timestamp.from(cutoff));
        for (UUID vendorId : vendors) {
            try {
                perItem.executeWithoutResult(s -> purgeVendor(vendorId, cutoff));
            } catch (RuntimeException e) {
                log.error("Retention purge of documents of vendor {} failed ({})", vendorId, e.getClass().getSimpleName());
            }
        }
    }

    private void purgeVendor(UUID vendorId, Instant cutoff) {
        // re-check under the row lock: the vendor may have been re-qualified since the candidate query
        List<Long> still = jdbc.queryForList(
                "select 1 from vendors where id = ? and status = 'REJECTED' and rejected_at <= ? for update",
                Long.class, vendorId, Timestamp.from(cutoff));
        if (still.isEmpty()) {
            return;
        }
        List<String> paths = new ArrayList<>(jdbc.queryForList(
                "delete from vendor_documents d using vendors v where v.id = ? and " + REJECTED_DOCS
                        + " returning d.storage_path", String.class, vendorId));
        paths.addAll(jdbc.queryForList(
                "delete from attachments a using vendors v where v.id = ? and " + REJECTED_ATTS
                        + " returning a.storage_path", String.class, vendorId));
        if (paths.isEmpty()) {
            return;
        }
        Map<String, Object> detail = new HashMap<>();
        detail.put("vendorId", vendorId.toString());
        detail.put("count", paths.size());
        detail.put("actor", "system");
        audit.record("VENDOR", vendorId, "RETENTION_DOCUMENTS_PURGED", null, detail);
        paths.forEach(p -> StorageCleanup.deleteAfterCommit(storage, p));
    }

    // ---- closed RFIs

    private void flagClosedRfis(Instant now) {
        Instant cutoff = now.atZone(ZoneOffset.UTC).minusYears(closedRfiYears).toInstant();
        List<UUID> rfis = jdbc.queryForList(
                "select id from rfis where status = 'CLOSED' and closed_at <= ? and not purge_eligible order by closed_at",
                UUID.class, Timestamp.from(cutoff));
        for (UUID id : rfis) {
            try {
                perItem.executeWithoutResult(s -> {
                    int n = jdbc.update("update rfis set purge_eligible = true where id = ? and not purge_eligible", id);
                    if (n > 0) {
                        int responses = jdbc.update("update rfi_responses set purge_eligible = true where rfi_id = ?", id);
                        Map<String, Object> detail = new HashMap<>();
                        detail.put("responses", responses);
                        detail.put("rfiId", id.toString());
                        detail.put("closedBefore", cutoff.toString());
                        detail.put("actor", "system");
                        audit.record("RFI", id, "RETENTION_FLAGGED", null, detail);
                    }
                });
            } catch (RuntimeException e) {
                log.error("Retention flagging of RFI {} failed ({})", id, e.getClass().getSimpleName());
            }
        }
    }

    // ---- orphan response attachments

    /** True for an attachment no draft/submitted answer of the uploader's response to that RFI mentions. */
    private static final String UNREFERENCED = "not exists (select 1 from vendors v join rfi_responses r "
            + "on r.vendor_id = v.id and r.rfi_id = a.owner_id where v.user_id = a.uploaded_by and ("
            + "lower(coalesce(r.draft_json::text, '')) like '%attachment:' || a.id::text || '%' or "
            + "lower(coalesce(r.submitted_json::text, '')) like '%attachment:' || a.id::text || '%'))";

    private void sweepOrphanAttachments(Instant now) {
        Instant cutoff = now.minus(java.time.Duration.ofDays(orphanDays));
        List<UUID> ids = jdbc.queryForList("select a.id from attachments a where a.owner_type = 'RESPONSE' "
                + "and a.created_at <= ? and " + UNREFERENCED + " order by a.created_at", UUID.class,
                Timestamp.from(cutoff));
        for (UUID id : ids) {
            try {
                perItem.executeWithoutResult(s -> sweep(id, cutoff));
            } catch (RuntimeException e) {
                log.error("Retention sweep of attachment {} failed ({})", id, e.getClass().getSimpleName());
            }
        }
    }

    private void sweep(UUID id, Instant cutoff) {
        // lock the row and re-evaluate the condition, so an answer saved since the candidate query keeps its file
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select a.storage_path, a.owner_id, a.original_name from attachments a where a.id = ? "
                        + "and a.owner_type = 'RESPONSE' and a.created_at <= ? and " + UNREFERENCED + " for update of a",
                id, Timestamp.from(cutoff));
        if (rows.isEmpty()) {
            return;
        }
        Map<String, Object> row = rows.get(0);
        jdbc.update("delete from attachments where id = ?", id);
        Map<String, Object> detail = new HashMap<>();
        detail.put("ownerType", "RESPONSE");
        detail.put("ownerId", String.valueOf(row.get("owner_id")));
        detail.put("fileName", row.get("original_name"));
        detail.put("actor", "system");
        audit.record("ATTACHMENT", id, "ATTACHMENT_SWEPT", null, detail);
        StorageCleanup.deleteAfterCommit(storage, (String) row.get("storage_path"));
    }
}
