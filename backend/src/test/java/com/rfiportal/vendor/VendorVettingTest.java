package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.audit.AuditLog;
import com.rfiportal.audit.AuditService;
import com.rfiportal.notify.DomainEvents.VendorQualified;
import com.rfiportal.notify.DomainEvents.VendorRejected;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@RecordApplicationEvents
class VendorVettingTest extends VendorTestSupport {

    @Autowired AuditService audit;
    @Autowired VendorService vendorService;
    @Autowired ApplicationEvents events;

    private ResultActions decide(UUID id, String action, RequestPostProcessor who, String note) throws Exception {
        var req = post("/api/vendors/" + id + "/" + action).with(who);
        if (note != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("note", note)));
        }
        return mvc.perform(req);
    }

    private List<AuditLog> auditFor(UUID id, String action) {
        return audit.history("VENDOR", id).stream().filter(a -> a.getAction().equals(action)).toList();
    }

    @Test
    void legalQualifies_vendorBecomesQualified_andAudited() throws Exception {
        TestVendor v = newVendor("sub-vet-q", VendorStatus.DOCS_SUBMITTED);
        String body = decide(v.vendorId(), "qualify", legal(), "All good").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).get("status").asText()).isEqualTo("QUALIFIED");
        assertThat(json.readTree(body).get("decisionNote").asText()).isEqualTo("All good");
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.QUALIFIED);
        assertThat(vendorService.isQualified(v.userId())).isTrue();

        List<AuditLog> entries = auditFor(v.vendorId(), "VENDOR_QUALIFIED");
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getDetail()).containsEntry("from", "DOCS_SUBMITTED").containsEntry("to", "QUALIFIED")
                .containsEntry("note", "All good");
        assertThat(events.stream(VendorQualified.class).filter(e -> e.vendorId().equals(v.vendorId()))).hasSize(1);
    }

    @Test
    void isQualified_falseUntilQualified_andForNullUser() throws Exception {
        TestVendor v = newVendor("sub-vet-gate", VendorStatus.DOCS_SUBMITTED);
        assertThat(vendorService.isQualified(v.userId())).isFalse();
        assertThat(vendorService.isQualified(null)).isFalse();
    }

    @Test
    void qualifyFromRejected_ok_andRequalifyIsIdempotentWithoutSecondEvent() throws Exception {
        TestVendor v = newVendor("sub-vet-rq", VendorStatus.REJECTED);
        decide(v.vendorId(), "qualify", legal(), null).andExpect(status().isOk());
        decide(v.vendorId(), "qualify", legal(), "again").andExpect(status().isOk());
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.QUALIFIED);
        assertThat(events.stream(VendorQualified.class).filter(e -> e.vendorId().equals(v.vendorId()))).hasSize(1);
        assertThat(auditFor(v.vendorId(), "VENDOR_QUALIFIED")).hasSize(2);
    }

    @Test
    void qualifyFromRegistered_409() throws Exception {
        TestVendor v = newVendor("sub-vet-reg", VendorStatus.REGISTERED);
        decide(v.vendorId(), "qualify", legal(), null).andExpect(status().isConflict());
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.REGISTERED);
        assertThat(auditFor(v.vendorId(), "VENDOR_QUALIFIED")).isEmpty();
        TestVendor e = newVendor("sub-vet-exp", VendorStatus.EXPIRED);
        decide(e.vendorId(), "qualify", legal(), null).andExpect(status().isConflict());
    }

    @Test
    void rejectWithNote_rejectsAndAudits() throws Exception {
        TestVendor v = newVendor("sub-vet-rej", VendorStatus.DOCS_SUBMITTED);
        String body = decide(v.vendorId(), "reject", legal(), "Credit check expired").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).get("status").asText()).isEqualTo("REJECTED");
        assertThat(json.readTree(body).get("decisionNote").asText()).isEqualTo("Credit check expired");
        AuditLog a = auditFor(v.vendorId(), "VENDOR_REJECTED").get(0);
        assertThat(a.getDetail()).containsEntry("from", "DOCS_SUBMITTED").containsEntry("to", "REJECTED")
                .containsEntry("note", "Credit check expired");
        assertThat(events.stream(VendorRejected.class).filter(e -> e.vendorId().equals(v.vendorId()))).hasSize(1);
    }

    @Test
    void rejectFromQualified_ok_butFromRegisteredOrRejected_409() throws Exception {
        TestVendor q = newVendor("sub-vet-rq2", VendorStatus.QUALIFIED);
        decide(q.vendorId(), "reject", legal(), "revoked").andExpect(status().isOk());
        decide(q.vendorId(), "reject", legal(), "again").andExpect(status().isConflict());
        TestVendor r = newVendor("sub-vet-rr", VendorStatus.REGISTERED);
        decide(r.vendorId(), "reject", legal(), "no").andExpect(status().isConflict());
    }

    @Test
    void rejectWithoutNote_400() throws Exception {
        TestVendor v = newVendor("sub-vet-nonote", VendorStatus.DOCS_SUBMITTED);
        decide(v.vendorId(), "reject", legal(), null).andExpect(status().isBadRequest());
        decide(v.vendorId(), "reject", legal(), "   ").andExpect(status().isBadRequest());
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.DOCS_SUBMITTED);
    }

    @Test
    void smeCannotQualify_403() throws Exception {
        TestVendor v = newVendor("sub-vet-sme", VendorStatus.DOCS_SUBMITTED);
        decide(v.vendorId(), "qualify", sme(), null).andExpect(status().isForbidden());
        decide(v.vendorId(), "reject", sme(), "x").andExpect(status().isForbidden());
        decide(v.vendorId(), "prevet", sme(), null).andExpect(status().isForbidden());
        decide(v.vendorId(), "qualify", admin(), null).andExpect(status().isForbidden());
        decide(v.vendorId(), "qualify", v.caller(), null).andExpect(status().isForbidden());
        decide(v.vendorId(), "qualify", as("x", "vendor_role"), null).andExpect(status().isForbidden());
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.DOCS_SUBMITTED);
    }

    @Test
    void unauthenticated_401() throws Exception {
        UUID id = newVendor("sub-vet-401", VendorStatus.DOCS_SUBMITTED).vendorId();
        mvc.perform(post("/api/vendors/" + id + "/qualify")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vendors")).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownVendor_404() throws Exception {
        decide(UUID.randomUUID(), "qualify", legal(), null).andExpect(status().isNotFound());
        decide(UUID.randomUUID(), "reject", legal(), "x").andExpect(status().isNotFound());
        decide(UUID.randomUUID(), "prevet", legal(), null).andExpect(status().isNotFound());
    }

    @Test
    void prevet_skipsDocuments() throws Exception {
        for (VendorStatus s : VendorStatus.values()) {
            TestVendor v = newVendor("sub-vet-pre-" + s, s);
            decide(v.vendorId(), "prevet", s == VendorStatus.REGISTERED ? legal() : admin(), null)
                    .andExpect(status().isOk());
            assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.QUALIFIED);
            AuditLog a = auditFor(v.vendorId(), "VENDOR_PREVETTED").get(0);
            assertThat(a.getDetail()).containsEntry("from", s.name()).containsEntry("to", "QUALIFIED");
        }
        assertThat(jdbc.queryForObject("select count(*) from vendor_documents where vendor_id in "
                + "(select id from vendors where contact_email like 'sub-vet-pre-%')", Integer.class)).isZero();
    }

    @Test
    void concurrentDoubleQualify_serialisedByRowLock() throws Exception {
        TestVendor v = newVendor("sub-vet-conc", VendorStatus.DOCS_SUBMITTED);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<Integer> c = () -> {
                    go.await();
                    return decide(v.vendorId(), "qualify", legal(), "n").andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(c));
            }
            go.countDown();
            for (Future<Integer> f : results) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.QUALIFIED);
        List<AuditLog> entries = auditFor(v.vendorId(), "VENDOR_QUALIFIED");
        assertThat(entries).hasSize(2);
        // serialised: exactly one saw DOCS_SUBMITTED, the other saw the already-QUALIFIED vendor
        assertThat(entries.stream().map(a -> a.getDetail().get("from")).toList())
                .containsExactlyInAnyOrder("DOCS_SUBMITTED", "QUALIFIED");
    }

    @Test
    void concurrentQualifyAndReject_endInOneConsistentState() throws Exception {
        TestVendor v = newVendor("sub-vet-race", VendorStatus.DOCS_SUBMITTED);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> q = pool.submit(() -> {
                go.await();
                return decide(v.vendorId(), "qualify", legal(), "n").andReturn().getResponse().getStatus();
            });
            Future<Integer> r = pool.submit(() -> {
                go.await();
                return decide(v.vendorId(), "reject", legal(), "n").andReturn().getResponse().getStatus();
            });
            go.countDown();
            assertThat(q.get()).isEqualTo(200);
            assertThat(r.get()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        // both are valid from DOCS_SUBMITTED/QUALIFIED/REJECTED orderings; the audit trail must chain consistently
        List<AuditLog> trail = audit.history("VENDOR", v.vendorId());
        assertThat(trail).hasSize(2);
        assertThat(trail.get(1).getDetail().get("from")).isEqualTo(trail.get(0).getDetail().get("to"));
        assertThat(statusOf(v.vendorId()).name()).isEqualTo(trail.get(1).getDetail().get("to"));
    }

    @Test
    void list_byStatus_staffOnly_andNeverLeaksFullTaxId() throws Exception {
        TestVendor v = newVendor("sub-vet-list", VendorStatus.DOCS_SUBMITTED);
        TestVendor other = newVendor("sub-vet-list2", VendorStatus.REGISTERED);

        for (RequestPostProcessor who : List.of(legal(), admin())) {
            String body = mvc.perform(get("/api/vendors?status=DOCS_SUBMITTED").with(who)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode arr = json.readTree(body);
            List<String> ids = new ArrayList<>();
            arr.forEach(n -> {
                ids.add(n.get("id").asText());
                assertThat(n.get("status").asText()).isEqualTo("DOCS_SUBMITTED");
            });
            assertThat(ids).contains(v.vendorId().toString()).doesNotContain(other.vendorId().toString());
            assertThat(body).doesNotContain(v.taxId());
            assertThat(body).contains(v.taxId().substring(v.taxId().length() - 4));
        }
        mvc.perform(get("/api/vendors").with(legal())).andExpect(status().isOk());
        mvc.perform(get("/api/vendors?status=BOGUS").with(legal())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/vendors").with(sme())).andExpect(status().isForbidden());
        mvc.perform(get("/api/vendors").with(v.caller())).andExpect(status().isForbidden());
    }

    @Test
    void detail_neverContainsFullTaxId_andIsStaffOnly() throws Exception {
        TestVendor v = newVendor("sub-vet-detail", VendorStatus.DOCS_SUBMITTED);
        String body = mvc.perform(get("/api/vendors/" + v.vendorId()).with(legal())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(v.taxId()).doesNotContain("taxId\"").doesNotContain("taxIdHash");
        assertThat(json.readTree(body).get("taxIdLast4").asText()).hasSize(4);
        String decision = decide(v.vendorId(), "qualify", legal(), null).andReturn().getResponse().getContentAsString();
        assertThat(decision).doesNotContain(v.taxId());
        mvc.perform(get("/api/vendors/" + v.vendorId()).with(sme())).andExpect(status().isForbidden());
        mvc.perform(get("/api/vendors/" + UUID.randomUUID()).with(legal())).andExpect(status().isNotFound());
    }
}
