package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class DocumentUploadTest extends VendorTestSupport {

    @Value("${rfi.storage.dir}") String storageDir;

    static final byte[] PDF = "%PDF-1.7\n%test document\n".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
    static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};

    private ResultActions upload(RequestPostProcessor who, String type, String filename, String contentType, byte[] bytes)
            throws Exception {
        return mvc.perform(multipart("/api/vendor/documents")
                .file(new MockMultipartFile("file", filename, contentType, bytes)).param("type", type).with(who));
    }

    private UUID uploadOk(RequestPostProcessor who, String type) throws Exception {
        String body = upload(who, type, "doc.pdf", "application/pdf", PDF).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asText());
    }

    @Test
    void uploadBothDocs_movesToDocsSubmitted() throws Exception {
        TestVendor v = newVendor("sub-doc-both", VendorStatus.REGISTERED);
        uploadOk(v.caller(), "NDA");
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.REGISTERED);
        uploadOk(v.caller(), "CREDIT_CHECK");
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.DOCS_SUBMITTED);
    }

    @Test
    void uploadOnlyNda_staysRegistered() throws Exception {
        TestVendor v = newVendor("sub-doc-nda", VendorStatus.REGISTERED);
        uploadOk(v.caller(), "NDA");
        uploadOk(v.caller(), "NDA");
        uploadOk(v.caller(), "OTHER");
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.REGISTERED);
    }

    @Test
    void rejectedVendorReuploading_goesBackToDocsSubmitted() throws Exception {
        TestVendor v = newVendor("sub-doc-rej", VendorStatus.REGISTERED);
        uploadOk(v.caller(), "NDA");
        uploadOk(v.caller(), "CREDIT_CHECK");
        jdbc.update("update vendors set status = 'REJECTED', decision_note = 'bad' where id = ?", v.vendorId());
        uploadOk(v.caller(), "CREDIT_CHECK");
        assertThat(statusOf(v.vendorId())).isEqualTo(VendorStatus.DOCS_SUBMITTED);
    }

    @Test
    void reupload_keepsHistory_andMarksLatestCurrent() throws Exception {
        TestVendor v = newVendor("sub-doc-hist", VendorStatus.REGISTERED);
        UUID first = uploadOk(v.caller(), "NDA");
        UUID second = uploadOk(v.caller(), "NDA");
        JsonNode docs = json.readTree(mvc.perform(get("/api/vendor/profile").with(v.caller()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("documents");
        assertThat(docs).hasSize(2);
        for (JsonNode d : docs) {
            boolean isSecond = d.get("id").asText().equals(second.toString());
            assertThat(d.get("current").asBoolean()).isEqualTo(isSecond);
            assertThat(d.has("storagePath")).isFalse();
        }
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void pngAndJpgAreAccepted() throws Exception {
        TestVendor v = newVendor("sub-doc-img", VendorStatus.REGISTERED);
        upload(v.caller(), "OTHER", "a.png", "image/png", PNG).andExpect(status().isCreated());
        upload(v.caller(), "OTHER", "b.JPG", "image/jpeg", JPG).andExpect(status().isCreated());
        upload(v.caller(), "OTHER", "c.jpeg", "image/jpeg", JPG).andExpect(status().isCreated());
    }

    @Test
    void uploadExe_400() throws Exception {
        TestVendor v = newVendor("sub-doc-exe", VendorStatus.REGISTERED);
        upload(v.caller(), "NDA", "setup.exe", "application/octet-stream", "MZ\u0090\u0000".getBytes(StandardCharsets.ISO_8859_1))
                .andExpect(status().isBadRequest());
    }

    @Test
    void pdfNameWithExeContent_400() throws Exception {
        TestVendor v = newVendor("sub-doc-magic", VendorStatus.REGISTERED);
        upload(v.caller(), "NDA", "invoice.pdf", "application/pdf", "MZ\u0090\u0000\u0003\u0000\u0000\u0000".getBytes(StandardCharsets.ISO_8859_1))
                .andExpect(status().isBadRequest());
        upload(v.caller(), "NDA", "pic.png", "image/png", PDF).andExpect(status().isBadRequest());
    }

    @Test
    void contentTypeMismatchOrMissing_400() throws Exception {
        TestVendor v = newVendor("sub-doc-ct", VendorStatus.REGISTERED);
        upload(v.caller(), "NDA", "doc.pdf", "image/png", PDF).andExpect(status().isBadRequest());
        upload(v.caller(), "NDA", "doc.pdf", "text/html", PDF).andExpect(status().isBadRequest());
        upload(v.caller(), "NDA", "doc.pdf", "application/pdf", new byte[0]).andExpect(status().isBadRequest());
    }

    @Test
    void uploadOver10MB_400() throws Exception {
        TestVendor v = newVendor("sub-doc-big", VendorStatus.REGISTERED);
        byte[] big = new byte[10 * 1024 * 1024 + 1];
        System.arraycopy(PDF, 0, big, 0, PDF.length);
        upload(v.caller(), "NDA", "big.pdf", "application/pdf", big).andExpect(status().isBadRequest());
        byte[] ok = new byte[10 * 1024 * 1024];
        System.arraycopy(PDF, 0, ok, 0, PDF.length);
        upload(v.caller(), "NDA", "ok.pdf", "application/pdf", ok).andExpect(status().isCreated());
    }

    @Test
    void invalidType_400() throws Exception {
        TestVendor v = newVendor("sub-doc-type", VendorStatus.REGISTERED);
        upload(v.caller(), "PASSPORT", "doc.pdf", "application/pdf", PDF).andExpect(status().isBadRequest());
    }

    @Test
    void pathTraversalFilename_storedSafely() throws Exception {
        TestVendor v = newVendor("sub-doc-trav", VendorStatus.REGISTERED);
        String body = upload(v.caller(), "NDA", "../../../etc/evil.pdf", "application/pdf", PDF)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).get("fileName").asText()).isEqualTo("evil.pdf");
        String path = jdbc.queryForObject("select storage_path from vendor_documents where id = ?", String.class,
                UUID.fromString(json.readTree(body).get("id").asText()));
        assertThat(path).doesNotContain("..").doesNotContain("evil");
        Path root = Path.of(storageDir).toAbsolutePath().normalize();
        Path file = root.resolve(path).normalize();
        assertThat(file).startsWith(root);
        assertThat(Files.readAllBytes(file)).isEqualTo(PDF);

        String windows = upload(v.caller(), "OTHER", "C:\\temp\\..\\x\u0000y.pdf", "application/pdf", PDF)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(windows).get("fileName").asText()).isEqualTo("xy.pdf");
    }

    @Test
    void longFilename_truncatedTo255() throws Exception {
        TestVendor v = newVendor("sub-doc-long", VendorStatus.REGISTERED);
        String body = upload(v.caller(), "OTHER", "a".repeat(400) + ".pdf", "application/pdf", PDF)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String name = json.readTree(body).get("fileName").asText();
        assertThat(name).hasSize(255).endsWith(".pdf");
    }

    @Test
    void vendorDownloadsOwnDocument_withSafeHeaders() throws Exception {
        TestVendor v = newVendor("sub-doc-own", VendorStatus.REGISTERED);
        UUID doc = uploadOk(v.caller(), "NDA");
        byte[] got = mvc.perform(get("/api/vendor/documents/" + doc).with(v.caller()))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(got).isEqualTo(PDF);
    }

    @Test
    void vendorCannotDownloadOtherVendorsDocument_404() throws Exception {
        TestVendor a = newVendor("sub-doc-a", VendorStatus.REGISTERED);
        TestVendor b = newVendor("sub-doc-b", VendorStatus.REGISTERED);
        UUID doc = uploadOk(a.caller(), "NDA");
        mvc.perform(get("/api/vendor/documents/" + doc).with(b.caller())).andExpect(status().isNotFound());
        mvc.perform(get("/api/vendor/documents/" + UUID.randomUUID()).with(b.caller())).andExpect(status().isNotFound());
    }

    @Test
    void staffDownload_legalAndAdminOnly() throws Exception {
        TestVendor a = newVendor("sub-doc-staff", VendorStatus.REGISTERED);
        TestVendor other = newVendor("sub-doc-staff2", VendorStatus.REGISTERED);
        UUID doc = uploadOk(a.caller(), "NDA");
        String url = "/api/vendors/" + a.vendorId() + "/documents/" + doc;
        mvc.perform(get(url).with(legal())).andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        mvc.perform(get(url).with(admin())).andExpect(status().isOk());
        mvc.perform(get(url).with(sme())).andExpect(status().isForbidden());
        mvc.perform(get(url).with(other.caller())).andExpect(status().isForbidden());
        // a document id that belongs to another vendor is not reachable through this vendor's path
        mvc.perform(get("/api/vendors/" + other.vendorId() + "/documents/" + doc).with(legal()))
                .andExpect(status().isNotFound());
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
    }

    @Test
    void unauthenticated_401() throws Exception {
        mvc.perform(multipart("/api/vendor/documents")
                .file(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF)).param("type", "NDA"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vendor/profile")).andExpect(status().isUnauthorized());
    }

    @Test
    void nonVendorRoles_403() throws Exception {
        upload(sme(), "NDA", "a.pdf", "application/pdf", PDF).andExpect(status().isForbidden());
        mvc.perform(get("/api/vendor/profile").with(legal())).andExpect(status().isForbidden());
    }

    // ---- profile

    private String profileJson(String legalName) throws Exception {
        Map<String, Object> addr = Map.of("line1", "1 Main St", "city", "Austin", "state", "TX", "postalCode", "78701",
                "country", "US");
        return json.writeValueAsString(Map.of("legalName", legalName, "entityType", "LLC", "registeredAddress", addr,
                "owners", java.util.List.of(Map.of("name", "Jo", "title", "CEO", "ownershipPercent", 60)),
                "competentAuthority", Map.of("firstName", "A", "lastName", "B", "title", "CFO", "phone", "555-1234")));
    }

    private ResultActions putProfile(RequestPostProcessor who, String body) throws Exception {
        return mvc.perform(put("/api/vendor/profile").with(who).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void profileUpdate_allowedUntilQualified() throws Exception {
        for (VendorStatus s : new VendorStatus[] {VendorStatus.REGISTERED, VendorStatus.DOCS_SUBMITTED, VendorStatus.REJECTED}) {
            TestVendor v = newVendor("sub-prof-" + s, s);
            String res = putProfile(v.caller(), profileJson("New Name " + s)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(json.readTree(res).get("legalName").asText()).isEqualTo("New Name " + s);
            assertThat(statusOf(v.vendorId())).isEqualTo(s);
        }
    }

    @Test
    void profileUpdate_409WhenQualifiedOrExpired() throws Exception {
        for (VendorStatus s : new VendorStatus[] {VendorStatus.QUALIFIED, VendorStatus.EXPIRED}) {
            TestVendor v = newVendor("sub-prof409-" + s, s);
            putProfile(v.caller(), profileJson("X")).andExpect(status().isConflict());
        }
    }

    @Test
    void profileUpdate_invalidBody400_andForeignRole403() throws Exception {
        TestVendor v = newVendor("sub-prof-bad", VendorStatus.REGISTERED);
        putProfile(v.caller(), "{\"legalName\":\"\"}").andExpect(status().isBadRequest());
        putProfile(sme(), profileJson("X")).andExpect(status().isForbidden());
    }

    @Test
    void profile_showsOwnStatusAndDecisionNote_neverFullTaxId() throws Exception {
        TestVendor v = newVendor("sub-prof-get", VendorStatus.REJECTED);
        jdbc.update("update vendors set decision_note = 'Missing docs' where id = ?", v.vendorId());
        String body = mvc.perform(get("/api/vendor/profile").with(v.caller())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode n = json.readTree(body);
        assertThat(n.get("status").asText()).isEqualTo("REJECTED");
        assertThat(n.get("decisionNote").asText()).isEqualTo("Missing docs");
        assertThat(n.get("taxIdLast4").asText()).isEqualTo(v.taxId().substring(v.taxId().length() - 4));
        assertThat(body).doesNotContain(v.taxId());
    }
}
