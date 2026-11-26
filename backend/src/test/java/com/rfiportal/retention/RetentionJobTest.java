package com.rfiportal.retention;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.rfiportal.rfi.WorkflowTestSupport;
import com.rfiportal.vendor.DocumentStorage;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

class RetentionJobTest extends WorkflowTestSupport {

    @Autowired RetentionJob job;
    @Autowired DocumentStorage storage;
    @Autowired DataSource dataSource;

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static Timestamp ago(long days) { return Timestamp.from(NOW.minus(days, ChronoUnit.DAYS)); }

    private static final long OVER_2Y = 2 * 365 + 10;
    private static final long UNDER_2Y = 2 * 365 - 10;

    private TestVendor rejectedVendor(long rejectedDaysAgo) {
        TestVendor v = newVendor("sub-ret-" + UUID.randomUUID(), "REJECTED");
        jdbc.update("update vendors set rejected_at = ? where id = ?", ago(rejectedDaysAgo), v.vendorId());
        return v;
    }

    private String file(String content) throws Exception {
        return storage.save("retention-test", new MockMultipartFile("file", "f.pdf", "application/pdf", content.getBytes()));
    }

    private boolean stored(String path) {
        try (var in = storage.load(path)) {
            return in != null;
        } catch (Exception e) {
            return false;
        }
    }

    private record Doc(UUID id, String path) {}

    /** A document uploaded 30 days before the vendor's rejection (so it belongs to the rejected vetting). */
    private Doc document(UUID vendorId) throws Exception {
        Timestamp rejectedAt = jdbc.queryForObject("select rejected_at from vendors where id = ?", Timestamp.class, vendorId);
        return documentAt(vendorId, Timestamp.from(rejectedAt.toInstant().minus(30, ChronoUnit.DAYS)));
    }

    private Doc documentAt(UUID vendorId, Timestamp uploadedAt) throws Exception {
        UUID id = UUID.randomUUID();
        String path = file("doc " + id);
        jdbc.update("insert into vendor_documents (id, vendor_id, doc_type, file_name, storage_path, uploaded_at) "
                + "values (?,?, 'NDA','n.pdf',?,?)", id, vendorId, path, uploadedAt);
        return new Doc(id, path);
    }

    private UUID someRfi(String status, Timestamp closedAt) {
        UUID id = UUID.randomUUID();
        UUID creator = users.findByKeycloakSub("sub-wf-sme").map(u -> u.getId())
                .orElseGet(() -> users.saveAndFlush(new com.rfiportal.user.UserAccount(UUID.randomUUID(), "sub-wf-sme",
                        "sub-wf-sme@example.com")).getId());
        jdbc.update("insert into rfis (id, rfi_number, title, status, created_by, closed_at) values (?,?,?,?,?,?)",
                id, "RET-" + id.toString().substring(0, 12), "Retention RFI", status, creator, closedAt);
        return id;
    }

    private Doc responseAttachment(TestVendor v, UUID rfiId, long daysOld) throws Exception {
        UUID id = UUID.randomUUID();
        String path = file("att " + id);
        jdbc.update("insert into attachments (id, owner_type, owner_id, original_name, storage_path, content_type, size_bytes, uploaded_by, created_at) "
                + "values (?, 'RESPONSE', ?, 'a.pdf', ?, 'application/pdf', 5, ?, ?)", id, rfiId, path, v.userId(), ago(daysOld));
        return new Doc(id, path);
    }

    private void response(TestVendor v, UUID rfiId, String draft, String submitted) {
        jdbc.update("insert into rfi_responses (id, rfi_id, vendor_id, status, draft_json, submitted_json) "
                + "values (?,?,?,?, ?::jsonb, ?::jsonb)", UUID.randomUUID(), rfiId, v.vendorId(),
                submitted == null ? "DRAFT" : "SUBMITTED", draft, submitted);
    }

    private boolean docExists(UUID id) {
        return jdbc.queryForObject("select count(*) from vendor_documents where id = ?", Integer.class, id) > 0;
    }

    private boolean attExists(UUID id) {
        return jdbc.queryForObject("select count(*) from attachments where id = ?", Integer.class, id) > 0;
    }

    private int audits(String action, String entityId) {
        return jdbc.queryForObject("select count(*) from audit_log where action = ? and entity_id = ?", Integer.class,
                action, entityId);
    }

    // ---- rejected vendors

    @Test
    void retention_deletesOldRejectedVendorDocs_butNotRecent() throws Exception {
        TestVendor old = rejectedVendor(OVER_2Y);
        TestVendor recent = rejectedVendor(UNDER_2Y);
        TestVendor qualifiedOld = newVendor("sub-ret-q-" + UUID.randomUUID(), "QUALIFIED");
        jdbc.update("update vendors set rejected_at = ? where id = ?", ago(OVER_2Y), qualifiedOld.vendorId()); // stale, not REJECTED now
        Doc oldDoc = document(old.vendorId());
        Doc recentDoc = document(recent.vendorId());
        Doc qualifiedDoc = document(qualifiedOld.vendorId());
        UUID rfi = someRfi("PUBLISHED", null);
        Doc oldAtt = responseAttachment(old, rfi, OVER_2Y + 30);
        Doc recentAtt = responseAttachment(recent, rfi, 1);

        job.run(CLOCK);

        assertThat(docExists(oldDoc.id())).isFalse();
        assertThat(stored(oldDoc.path())).isFalse();
        assertThat(attExists(oldAtt.id())).isFalse();
        assertThat(stored(oldAtt.path())).isFalse();
        assertThat(docExists(recentDoc.id())).isTrue();
        assertThat(stored(recentDoc.path())).isTrue();
        assertThat(attExists(recentAtt.id())).isTrue();
        assertThat(docExists(qualifiedDoc.id())).isTrue();
        assertThat(stored(qualifiedDoc.path())).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from vendors where id = ?", Integer.class, old.vendorId())).isEqualTo(1);

        assertThat(audits("RETENTION_DOCUMENTS_PURGED", old.vendorId().toString())).isEqualTo(1);
        var detail = jdbc.queryForMap("select actor_id, detail->>'vendorId' v, detail->>'count' c from audit_log "
                + "where action = 'RETENTION_DOCUMENTS_PURGED' and entity_id = ?", old.vendorId().toString());
        assertThat(detail.get("actor_id")).isNull();
        assertThat(detail.get("v")).isEqualTo(old.vendorId().toString());
        assertThat(detail.get("c")).isEqualTo("2");
        assertThat(audits("RETENTION_DOCUMENTS_PURGED", recent.vendorId().toString())).isZero();
    }

    @Test
    void rejectingAVendorRecordsRejectedAt() throws Exception {
        TestVendor v = newVendor("sub-ret-rej-" + UUID.randomUUID(), "DOCS_SUBMITTED");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/vendors/" + v.vendorId() + "/reject").with(legal())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"note\":\"no\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        assertThat(jdbc.queryForObject("select rejected_at from vendors where id = ?", Timestamp.class, v.vendorId()))
                .isNotNull();
    }

    // ---- closed RFIs

    @Test
    void retention_flagsButDoesNotDeleteOldClosedRfis() {
        UUID old = someRfi("CLOSED", ago(7 * 365 + 10));
        UUID recent = someRfi("CLOSED", ago(7 * 365 - 10));
        UUID published = someRfi("PUBLISHED", null);
        TestVendor v = newVendor("sub-ret-resp-" + UUID.randomUUID(), "QUALIFIED");
        response(v, old, "{}", "{}");
        TestVendor v2 = newVendor("sub-ret-resp2-" + UUID.randomUUID(), "QUALIFIED");
        response(v2, old, "{}", null);
        response(v, recent, "{}", "{}");

        job.run(CLOCK);

        assertThat(jdbc.queryForObject("select count(*) from rfi_responses where rfi_id = ? and purge_eligible", Integer.class, old))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from rfi_responses where rfi_id = ? and purge_eligible", Integer.class, recent))
                .isZero();
        assertThat(jdbc.queryForObject("select (detail->>'responses')::int from audit_log where action = 'RETENTION_FLAGGED' "
                + "and entity_id = ?", Integer.class, old.toString())).isEqualTo(2);

        assertThat(flag(old)).isTrue();
        assertThat(flag(recent)).isFalse();
        assertThat(flag(published)).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from rfis where id = ?", Integer.class, old)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from rfi_responses where rfi_id = ?", Integer.class, old)).isEqualTo(2);
        assertThat(audits("RETENTION_FLAGGED", old.toString())).isEqualTo(1);
        assertThat(audits("RETENTION_FLAGGED", recent.toString())).isZero();
    }

    private boolean flag(UUID rfi) {
        return jdbc.queryForObject("select purge_eligible from rfis where id = ?", Boolean.class, rfi);
    }

    // ---- orphan attachments

    @Test
    void sweepsOnlyUnreferencedOldResponseAttachments() throws Exception {
        TestVendor v = newVendor("sub-ret-orph-" + UUID.randomUUID(), "QUALIFIED");
        UUID rfi = someRfi("PUBLISHED", null);
        Doc orphan = responseAttachment(v, rfi, 40);
        Doc young = responseAttachment(v, rfi, 5);
        Doc draftRef = responseAttachment(v, rfi, 40);
        Doc submittedRef = responseAttachment(v, rfi, 40);
        response(v, rfi, "{\"q\":[{\"content\":\"attachment:" + draftRef.id() + "\"}]}",
                "{\"q\":[{\"content\":\"attachment:" + submittedRef.id().toString().toUpperCase() + "\"}]}");
        TestVendor other = newVendor("sub-ret-orph2-" + UUID.randomUUID(), "QUALIFIED");
        Doc otherOrphan = responseAttachment(other, rfi, 40); // the other vendor's answers do not reference it

        job.run(CLOCK);

        assertThat(attExists(orphan.id())).isFalse();
        assertThat(stored(orphan.path())).isFalse();
        assertThat(attExists(otherOrphan.id())).isFalse();
        assertThat(attExists(young.id())).isTrue();
        assertThat(attExists(draftRef.id())).isTrue();
        assertThat(stored(draftRef.path())).isTrue();
        assertThat(attExists(submittedRef.id())).isTrue();
        assertThat(stored(submittedRef.path())).isTrue();
        assertThat(audits("ATTACHMENT_SWEPT", orphan.id().toString())).isEqualTo(1);
        assertThat(audits("ATTACHMENT_SWEPT", draftRef.id().toString())).isZero();
    }

    @Test
    void sweepKeepsReferenceInDraftOnlyOrSubmittedOnly() throws Exception {
        TestVendor v = newVendor("sub-ret-ds-" + UUID.randomUUID(), "QUALIFIED");
        UUID rfi = someRfi("PUBLISHED", null);
        Doc d = responseAttachment(v, rfi, 60);
        response(v, rfi, "{\"q\":\"attachment:" + d.id() + "\"}", null);
        TestVendor v2 = newVendor("sub-ret-ds2-" + UUID.randomUUID(), "QUALIFIED");
        UUID rfi2 = someRfi("PUBLISHED", null);
        Doc s = responseAttachment(v2, rfi2, 60);
        response(v2, rfi2, "{}", "{\"q\":\"attachment:" + s.id() + "\"}");

        job.run(CLOCK);

        assertThat(attExists(d.id())).isTrue();
        assertThat(attExists(s.id())).isTrue();
    }

    // ---- behaviour of the run itself

    @Test
    void runTwice_isIdempotent() throws Exception {
        TestVendor old = rejectedVendor(OVER_2Y);
        document(old.vendorId());
        UUID closed = someRfi("CLOSED", ago(7 * 365 + 10));
        TestVendor v = newVendor("sub-ret-idem-" + UUID.randomUUID(), "QUALIFIED");
        Doc orphan = responseAttachment(v, someRfi("PUBLISHED", null), 40);

        job.run(CLOCK);
        job.run(CLOCK);

        assertThat(audits("RETENTION_DOCUMENTS_PURGED", old.vendorId().toString())).isEqualTo(1);
        assertThat(audits("RETENTION_FLAGGED", closed.toString())).isEqualTo(1);
        assertThat(audits("ATTACHMENT_SWEPT", orphan.id().toString())).isEqualTo(1);
    }

    @Test
    void lockHeld_runIsSkipped() throws Exception {
        TestVendor old = rejectedVendor(OVER_2Y);
        Doc d = document(old.vendorId());
        try (Connection c = dataSource.getConnection()) {
            try (var st = c.prepareStatement("select pg_advisory_lock(?)")) {
                st.setLong(1, RetentionJob.LOCK_KEY);
                st.execute();
            }
            try {
                job.run(CLOCK);
                assertThat(docExists(d.id())).isTrue();
            } finally {
                try (var st = c.prepareStatement("select pg_advisory_unlock(?)")) {
                    st.setLong(1, RetentionJob.LOCK_KEY);
                    st.execute();
                }
            }
        }
        job.run(CLOCK);
        assertThat(docExists(d.id())).isFalse();
    }

    @Test
    void oneVendorFailing_doesNotStopTheOthers_andLogsNoThrowableOrAddress() throws Exception {
        TestVendor bad = rejectedVendor(OVER_2Y);
        TestVendor good = rejectedVendor(OVER_2Y);
        Doc badDoc = document(bad.vendorId());
        Doc goodDoc = document(good.vendorId());
        jdbc.execute("create or replace function ret_fail() returns trigger as $$ begin "
                + "if old.vendor_id = '" + bad.vendorId() + "'::uuid then raise exception 'boom'; end if; "
                + "return old; end $$ language plpgsql");
        jdbc.execute("create trigger ret_fail_trg before delete on vendor_documents for each row execute function ret_fail()");
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(RetentionJob.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setAdditive(false); // keep the expected error out of the test console
        try {
            job.run(CLOCK);
        } finally {
            logger.setAdditive(true);
            logger.detachAppender(appender);
            jdbc.execute("drop trigger ret_fail_trg on vendor_documents");
            jdbc.execute("drop function ret_fail()");
        }
        assertThat(docExists(badDoc.id())).isTrue();
        assertThat(stored(badDoc.path())).isTrue();
        assertThat(docExists(goodDoc.id())).isFalse();
        List<ILoggingEvent> events = appender.list;
        assertThat(events).anySatisfy(e -> assertThat(e.getFormattedMessage()).contains(bad.vendorId().toString()));
        assertThat(events).allSatisfy(e -> {
            assertThat(e.getThrowableProxy()).isNull();
            assertThat(e.getFormattedMessage()).doesNotContain("@").doesNotContain("boom");
        });
    }

    // ---- fix round: only the rejected vetting's files, submitted records kept, exact boundary

    @Test
    void purgesOnlyFilesUploadedAtOrBeforeTheRejection() throws Exception {
        TestVendor v = rejectedVendor(OVER_2Y);
        Doc before = document(v.vendorId());
        Doc atRejection = documentAt(v.vendorId(), jdbc.queryForObject("select rejected_at from vendors where id = ?", Timestamp.class, v.vendorId()));
        Doc after = documentAt(v.vendorId(), Timestamp.from(NOW.minus(1, ChronoUnit.DAYS))); // re-applying while still REJECTED
        UUID rfi = someRfi("PUBLISHED", null);
        Doc attBefore = responseAttachment(v, rfi, OVER_2Y + 30);
        Doc attAfter = responseAttachment(v, rfi, 1);

        job.run(CLOCK);

        assertThat(docExists(before.id())).isFalse();
        assertThat(docExists(atRejection.id())).isFalse();
        assertThat(docExists(after.id())).isTrue();
        assertThat(stored(after.path())).isTrue();
        assertThat(attExists(attBefore.id())).isFalse();
        assertThat(attExists(attAfter.id())).isTrue();
        assertThat(jdbc.queryForObject("select (detail->>'count')::int from audit_log where action = 'RETENTION_DOCUMENTS_PURGED' "
                + "and entity_id = ?", Integer.class, v.vendorId().toString())).isEqualTo(3);
    }

    @Test
    void nullRejectedAtNeverQualifies() throws Exception {
        TestVendor v = rejectedVendor(OVER_2Y);
        Doc d = document(v.vendorId());
        jdbc.update("update vendors set rejected_at = null where id = ?", v.vendorId());
        job.run(CLOCK);
        assertThat(docExists(d.id())).isTrue();
    }

    @Test
    void exactTwoYearBoundary() throws Exception {
        Instant exactly = NOW.atZone(ZoneOffset.UTC).minusYears(2).toInstant();
        TestVendor at = newVendor("sub-ret-b1-" + UUID.randomUUID(), "REJECTED");
        TestVendor oneSecondShort = newVendor("sub-ret-b2-" + UUID.randomUUID(), "REJECTED");
        jdbc.update("update vendors set rejected_at = ? where id = ?", Timestamp.from(exactly), at.vendorId());
        jdbc.update("update vendors set rejected_at = ? where id = ?", Timestamp.from(exactly.plusSeconds(1)), oneSecondShort.vendorId());
        Doc a = document(at.vendorId());
        Doc b = document(oneSecondShort.vendorId());
        job.run(CLOCK);
        assertThat(docExists(a.id())).isFalse();
        assertThat(docExists(b.id())).isTrue();
    }

    @Test
    void leavingRejected_clearsRejectedAt() {
        com.rfiportal.vendor.Vendor v = new com.rfiportal.vendor.Vendor(UUID.randomUUID(), null, "Co", "c@example.com");
        v.changeStatus(com.rfiportal.vendor.VendorStatus.REJECTED, "no", NOW);
        assertThat(v.getRejectedAt()).isEqualTo(NOW);
        v.changeStatus(com.rfiportal.vendor.VendorStatus.DOCS_SUBMITTED, null, NOW.plusSeconds(5));
        assertThat(v.getRejectedAt()).isNull();
    }

    @Test
    void rejectedPurge_keepsAttachmentsOfSubmittedResponses_butNotDraftOnlyReferences() throws Exception {
        TestVendor v = rejectedVendor(OVER_2Y);
        UUID rfi = someRfi("PUBLISHED", null);
        Doc submitted = responseAttachment(v, rfi, OVER_2Y + 30);
        Doc draftOnly = responseAttachment(v, rfi, OVER_2Y + 30);
        Doc none = responseAttachment(v, rfi, OVER_2Y + 30);
        response(v, rfi, "{\"q\":\"attachment:" + draftOnly.id() + "\"}",
                "{\"q\":\"attachment:" + submitted.id().toString().toUpperCase() + "\"}");

        job.run(CLOCK);

        assertThat(attExists(submitted.id())).isTrue();
        assertThat(stored(submitted.path())).isTrue();
        assertThat(attExists(draftOnly.id())).isFalse();
        assertThat(attExists(none.id())).isFalse();
    }
}
