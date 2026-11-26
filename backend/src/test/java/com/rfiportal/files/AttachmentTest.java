package com.rfiportal.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.rfi.WorkflowTestSupport;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.DocumentStorage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;

class AttachmentTest extends WorkflowTestSupport {

    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    static final byte[] PDF = "%PDF-1.7\n%attachment\n".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
    static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
    static final byte[] OLE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0, 0};
    static final byte[] EXE = "MZ\u0090\u0000\u0003\u0000\u0000\u0000".getBytes(StandardCharsets.ISO_8859_1);

    @Autowired FakeVirusScanner scanner;
    @Autowired AttachmentService attachmentService;
    @Autowired TransactionTemplate tx;
    @Autowired DocumentStorage storage;
    @Value("${rfi.storage.dir}") String storageDir;

    @AfterEach
    void resetScanner() {
        scanner.reset();
    }

    // ---- helpers

    static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bos)) {
            for (String e : entries) {
                z.putNextEntry(new ZipEntry(e));
                z.write("<x/>".getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    static byte[] docx() throws IOException { return zip("[Content_Types].xml", "word/document.xml"); }

    static byte[] withMarker(byte[] base) {
        byte[] m = FakeVirusScanner.MARKER.getBytes(StandardCharsets.US_ASCII);
        byte[] out = java.util.Arrays.copyOf(base, base.length + m.length);
        System.arraycopy(m, 0, out, base.length, m.length);
        return out;
    }

    private ResultActions uploadRfi(UUID rfi, RequestPostProcessor who, String filename, String ct, byte[] bytes)
            throws Exception {
        return mvc.perform(multipart("/api/rfis/" + rfi + "/attachments")
                .file(new MockMultipartFile("file", filename, ct, bytes)).with(who));
    }

    private UUID uploadRfiOk(UUID rfi) throws Exception {
        return id(uploadRfi(rfi, sme(), "spec.pdf", "application/pdf", PDF).andExpect(status().isCreated()));
    }

    private ResultActions uploadResp(UUID rfi, RequestPostProcessor who, String filename, String ct, byte[] bytes)
            throws Exception {
        return mvc.perform(multipart("/api/vendor/rfis/" + rfi + "/response/attachments")
                .file(new MockMultipartFile("file", filename, ct, bytes)).with(who));
    }

    private UUID respFile(UUID rfi, TestVendor v) throws Exception {
        String body = uploadResp(rfi, v.caller(), "answer.pdf", "application/pdf", PDF).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("fileId").asText());
    }

    private UUID id(ResultActions r) throws Exception {
        return UUID.fromString(json.readTree(r.andReturn().getResponse().getContentAsString()).get("id").asText());
    }

    private TestVendor qualified() {
        return newVendor("sub-att-" + UUID.randomUUID(), "QUALIFIED");
    }

    private long storedFiles(String ownerType, UUID ownerId) {
        Path dir = Path.of(storageDir).toAbsolutePath().normalize().resolve("attachments").resolve(ownerType)
                .resolve(ownerId.toString());
        if (!Files.exists(dir)) {
            return 0;
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.count();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private int rows(String ownerType, UUID ownerId) {
        return jdbc.queryForObject("select count(*) from attachments where owner_type = ? and owner_id = ?",
                Integer.class, ownerType, ownerId);
    }

    private int audits(String action) {
        return jdbc.queryForObject("select count(*) from audit_log where action = ?", Integer.class, action);
    }

    private ResultActions saveResponse(UUID rfi, RequestPostProcessor who, String answers) throws Exception {
        return mvc.perform(put("/api/vendor/rfis/" + rfi + "/response").with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("answersJson", answers))));
    }

    // ---- scanning

    @Test
    void infectedFile_400_andNotStored() throws Exception {
        UUID rfi = newRfi();
        uploadRfi(rfi, sme(), "bad.pdf", "application/pdf", withMarker(PDF)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The file was rejected because it contains malware"));
        assertThat(rows("RFI", rfi)).isZero();
        assertThat(storedFiles("RFI", rfi)).isZero();
        assertThat(scanner.scans.get()).isEqualTo(1);
    }

    @Test
    void scannerDown_503_andNothingStored() throws Exception {
        UUID rfi = newRfi();
        scanner.down = true;
        uploadRfi(rfi, sme(), "a.pdf", "application/pdf", PDF).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("File scanning is temporarily unavailable, please try again later"));
        assertThat(rows("RFI", rfi)).isZero();
        assertThat(storedFiles("RFI", rfi)).isZero();
    }

    @Test
    void responseAttachment_infectedAndScannerDown_nothingStored() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        uploadResp(rfi, v.caller(), "bad.pdf", "application/pdf", withMarker(PDF)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The file was rejected because it contains malware"));
        scanner.down = true;
        uploadResp(rfi, v.caller(), "a.pdf", "application/pdf", PDF).andExpect(status().isServiceUnavailable());
        assertThat(rows("RESPONSE", rfi)).isZero();
        assertThat(storedFiles("RESPONSE", rfi)).isZero();
    }

    @Test
    void vendorDocsUploadAlsoScanned() throws Exception {
        TestVendor v = newVendor("sub-att-doc-" + UUID.randomUUID(), "REGISTERED");
        int before = scanner.scans.get();
        mvc.perform(multipart("/api/vendor/documents")
                        .file(new MockMultipartFile("file", "nda.pdf", "application/pdf", withMarker(PDF))).param("type", "NDA").with(v.caller()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The file was rejected because it contains malware"));
        scanner.down = true;
        mvc.perform(multipart("/api/vendor/documents")
                        .file(new MockMultipartFile("file", "nda.pdf", "application/pdf", PDF)).param("type", "NDA").with(v.caller()))
                .andExpect(status().isServiceUnavailable());
        assertThat(scanner.scans.get()).isEqualTo(before + 2);
        assertThat(jdbc.queryForObject("select count(*) from vendor_documents where vendor_id = ?", Integer.class,
                v.vendorId())).isZero();
        Path dir = Path.of(storageDir).toAbsolutePath().normalize().resolve(v.vendorId().toString());
        assertThat(Files.exists(dir)).isFalse();
        // a clean file is still accepted and scanned
        scanner.down = false;
        mvc.perform(multipart("/api/vendor/documents")
                        .file(new MockMultipartFile("file", "nda.pdf", "application/pdf", PDF)).param("type", "NDA").with(v.caller()))
                .andExpect(status().isCreated());
    }

    @Test
    void invalidFile_isNotEvenScanned() throws Exception {
        UUID rfi = newRfi();
        uploadRfi(rfi, sme(), "x.exe", "application/octet-stream", EXE).andExpect(status().isBadRequest());
        assertThat(scanner.scans.get()).isZero();
    }

    // ---- type and size rules

    @Test
    void disallowedType_400() throws Exception {
        UUID rfi = newRfi();
        uploadRfi(rfi, sme(), "setup.exe", "application/octet-stream", EXE).andExpect(status().isBadRequest());
        uploadRfi(rfi, sme(), "invoice.pdf", "application/pdf", EXE).andExpect(status().isBadRequest());
        uploadRfi(rfi, sme(), "page.html", "text/html", "<html>".getBytes()).andExpect(status().isBadRequest());
        // declared content type disagrees with the extension
        uploadRfi(rfi, sme(), "a.pdf", "image/png", PDF).andExpect(status().isBadRequest());
        // docx that is not a zip, and a zip without [Content_Types].xml
        uploadRfi(rfi, sme(), "a.docx", DOCX, "PK\u0003\u0004 not really a zip".getBytes(StandardCharsets.ISO_8859_1))
                .andExpect(status().isBadRequest());
        uploadRfi(rfi, sme(), "b.docx", DOCX, zip("word/document.xml")).andExpect(status().isBadRequest());
        // a docx-named xlsx package, and a zip with a path-traversal entry
        uploadRfi(rfi, sme(), "c.docx", DOCX, zip("[Content_Types].xml", "xl/workbook.xml")).andExpect(status().isBadRequest());
        uploadRfi(rfi, sme(), "d.docx", DOCX, zip("[Content_Types].xml", "word/document.xml", "../../evil"))
                .andExpect(status().isBadRequest());
        // OLE extension with zip content and vice versa
        uploadRfi(rfi, sme(), "e.doc", "application/msword", docx()).andExpect(status().isBadRequest());
        uploadRfi(rfi, sme(), "f.docx", DOCX, OLE).andExpect(status().isBadRequest());
        // csv with a NUL byte or invalid UTF-8
        uploadRfi(rfi, sme(), "g.csv", "text/csv", "a,b\u0000\n".getBytes(StandardCharsets.UTF_8)).andExpect(status().isBadRequest());
        uploadRfi(rfi, sme(), "h.csv", "text/csv", new byte[] {'a', ',', (byte) 0xC3, 0x28}).andExpect(status().isBadRequest());
        uploadRfi(rfi, sme(), "i.pdf", "application/pdf", new byte[0]).andExpect(status().isBadRequest());
        assertThat(rows("RFI", rfi)).isZero();
        assertThat(storedFiles("RFI", rfi)).isZero();
    }

    @Test
    void zipWithTooManyEntries_400() throws Exception {
        UUID rfi = newRfi();
        String[] names = new String[10_002];
        names[0] = "[Content_Types].xml";
        names[1] = "word/document.xml";
        for (int i = 2; i < names.length; i++) {
            names[i] = "word/p" + i + ".xml";
        }
        uploadRfi(rfi, sme(), "many.docx", DOCX, zip(names)).andExpect(status().isBadRequest());
    }

    @Test
    void allAllowedTypesAreAccepted_withCanonicalContentType() throws Exception {
        UUID rfi = newRfi();
        Object[][] cases = {
            {"a.pdf", "application/pdf", PDF, "application/pdf"},
            {"b.png", "image/png", PNG, "image/png"},
            {"c.JPG", "image/jpeg", JPG, "image/jpeg"},
            {"d.doc", "application/msword", OLE, "application/msword"},
            {"e.xls", "application/vnd.ms-excel", OLE, "application/vnd.ms-excel"},
            {"f.docx", DOCX, docx(), DOCX},
            {"g.xlsx", XLSX, zip("[Content_Types].xml", "xl/workbook.xml"), XLSX},
            {"h.csv", "text/csv", "name,city\nZoë,Köln\n".getBytes(StandardCharsets.UTF_8), "text/csv"},
            {"i.csv", "application/vnd.ms-excel", "a,b\n".getBytes(StandardCharsets.UTF_8), "text/csv"},
        };
        for (Object[] c : cases) {
            ResultActions r = uploadRfi(rfi, sme(), (String) c[0], (String) c[1], (byte[]) c[2])
                    .andExpect(status().isCreated());
            assertThat(json.readTree(r.andReturn().getResponse().getContentAsString()).get("contentType").asText())
                    .isEqualTo(c[3]);
        }
        assertThat(rows("RFI", rfi)).isEqualTo(cases.length);
    }

    @Test
    void over25MB_400() throws Exception {
        UUID rfi = newRfi();
        byte[] big = new byte[25 * 1024 * 1024 + 1];
        System.arraycopy(PDF, 0, big, 0, PDF.length);
        uploadRfi(rfi, sme(), "big.pdf", "application/pdf", big).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("File exceeds the 25 MB limit"));
        byte[] ok = new byte[25 * 1024 * 1024];
        System.arraycopy(PDF, 0, ok, 0, PDF.length);
        uploadRfi(rfi, sme(), "ok.pdf", "application/pdf", ok).andExpect(status().isCreated());
    }

    // ---- RFI attachments: permissions, state, limits, storage

    @Test
    void ownerUploads_listed_downloadable_storedUnderUuidName_audited() throws Exception {
        UUID rfi = newRfi();
        ResultActions up = uploadRfi(rfi, sme(), "../../Spec ‮fdp.pdf", "application/pdf", PDF)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Spec fdp.pdf"))
                .andExpect(jsonPath("$.size").value(PDF.length));
        UUID att = id(up);
        String path = jdbc.queryForObject("select storage_path from attachments where id = ?", String.class, att);
        assertThat(path).startsWith("attachments/RFI/" + rfi + "/").doesNotContain("..").doesNotContain("Spec");
        assertThat(UUID.fromString(path.substring(path.lastIndexOf('/') + 1))).isNotNull();
        assertThat(audits("ATTACHMENT_UPLOADED")).isPositive();
        UUID actor = jdbc.queryForObject("select actor_id from audit_log where action = 'ATTACHMENT_UPLOADED' "
                + "and entity_id = ?", UUID.class, att.toString());
        assertThat(actor).isEqualTo(users.findByKeycloakSub("sub-wf-sme").orElseThrow().getId());

        mvc.perform(get("/api/rfis/" + rfi + "/attachments").with(legal())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(att.toString()));
        for (RequestPostProcessor staff : List.of(sme(), legal(), admin(), otherSme())) {
            byte[] got = mvc.perform(get("/api/attachments/" + att).with(staff)).andExpect(status().isOk())
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Content-Type", "application/pdf"))
                    .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                    .andReturn().getResponse().getContentAsByteArray();
            assertThat(got).isEqualTo(PDF);
        }
        mvc.perform(get("/api/attachments/" + att)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/attachments/" + UUID.randomUUID()).with(legal())).andExpect(status().isNotFound());
    }

    @Test
    void permissionsAndState() throws Exception {
        UUID rfi = newRfiWithSurvey();
        uploadRfi(rfi, otherSme(), "a.pdf", "application/pdf", PDF).andExpect(status().isForbidden());
        uploadRfi(rfi, admin(), "a.pdf", "application/pdf", PDF).andExpect(status().isForbidden());
        uploadRfi(rfi, qualified().caller(), "a.pdf", "application/pdf", PDF).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/rfis/" + rfi + "/attachments")
                .file(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF))).andExpect(status().isUnauthorized());
        uploadRfi(UUID.randomUUID(), sme(), "a.pdf", "application/pdf", PDF).andExpect(status().isNotFound());
        UUID a = uploadRfiOk(rfi);

        act(rfi, "submit", sme()).andExpect(status().isOk()); // LEGAL_REVIEW: legal and the owner may still change files
        uploadRfi(rfi, legal(), "b.pdf", "application/pdf", PDF).andExpect(status().isCreated());
        uploadRfi(rfi, sme(), "c.pdf", "application/pdf", PDF).andExpect(status().isCreated());

        act(rfi, "approve", legal()).andExpect(status().isOk()); // APPROVED: frozen
        uploadRfi(rfi, sme(), "d.pdf", "application/pdf", PDF).andExpect(status().isConflict());
        mvc.perform(delete("/api/rfis/" + rfi + "/attachments/" + a).with(sme())).andExpect(status().isConflict());
        act(rfi, "publish", sme()).andExpect(status().isOk());
        uploadRfi(rfi, sme(), "d.pdf", "application/pdf", PDF).andExpect(status().isConflict());
        assertThat(rows("RFI", rfi)).isEqualTo(3);
    }

    @Test
    void perRfiLimit_20() throws Exception {
        UUID rfi = newRfi();
        for (int i = 0; i < 20; i++) {
            uploadRfi(rfi, sme(), "f" + i + ".pdf", "application/pdf", PDF).andExpect(status().isCreated());
        }
        uploadRfi(rfi, sme(), "one-too-many.pdf", "application/pdf", PDF).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("An RFI can have at most 20 attachments"));
        assertThat(rows("RFI", rfi)).isEqualTo(20);
        assertThat(storedFiles("RFI", rfi)).isEqualTo(20);
    }

    @Test
    void delete_removesRowAndFile_audited_permissionsChecked() throws Exception {
        UUID rfi = newRfi();
        UUID other = newRfi();
        UUID att = uploadRfiOk(rfi);
        String path = jdbc.queryForObject("select storage_path from attachments where id = ?", String.class, att);
        Path file = Path.of(storageDir).toAbsolutePath().normalize().resolve(path);
        assertThat(file).exists();

        mvc.perform(delete("/api/rfis/" + rfi + "/attachments/" + att).with(otherSme())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/rfis/" + rfi + "/attachments/" + att).with(qualified().caller())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/rfis/" + other + "/attachments/" + att).with(sme())).andExpect(status().isNotFound());
        assertThat(file).exists();

        mvc.perform(delete("/api/rfis/" + rfi + "/attachments/" + att).with(sme())).andExpect(status().isNoContent());
        assertThat(file).doesNotExist();
        assertThat(rows("RFI", rfi)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'ATTACHMENT_DELETED' "
                + "and entity_id = ? and actor_id is not null", Integer.class, att.toString())).isEqualTo(1);
        mvc.perform(get("/api/attachments/" + att).with(sme())).andExpect(status().isNotFound());
    }

    // ---- vendor visibility of RFI attachments

    @Test
    void vendors_seeRfiAttachmentsOnlyWhenQualifiedAndPublished() throws Exception {
        UUID rfi = newRfiWithSurvey();
        UUID att = uploadRfiOk(rfi);
        TestVendor ok = qualified();
        TestVendor unqualified = newVendor("sub-att-uq-" + UUID.randomUUID(), "DOCS_SUBMITTED");

        // not published: even a qualified vendor gets 404
        mvc.perform(get("/api/rfis/" + rfi + "/attachments").with(ok.caller())).andExpect(status().isNotFound());
        mvc.perform(get("/api/attachments/" + att).with(ok.caller())).andExpect(status().isNotFound());

        act(rfi, "submit", sme()).andExpect(status().isOk());
        act(rfi, "approve", legal()).andExpect(status().isOk());
        act(rfi, "publish", sme()).andExpect(status().isOk());

        mvc.perform(get("/api/rfis/" + rfi + "/attachments").with(ok.caller())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/attachments/" + att).with(ok.caller())).andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        mvc.perform(get("/api/rfis/" + rfi + "/attachments").with(unqualified.caller())).andExpect(status().isNotFound());
    }

    @Test
    void unqualifiedVendorCannotDownloadRfiAttachment_404() throws Exception {
        UUID rfi = publishedRfiWithAttachment();
        UUID att = jdbc.queryForObject("select id from attachments where owner_id = ?", UUID.class, rfi);
        for (String s : List.of("REGISTERED", "DOCS_SUBMITTED", "REJECTED", "EXPIRED")) {
            TestVendor v = newVendor("sub-att-" + s + "-" + UUID.randomUUID(), s);
            mvc.perform(get("/api/attachments/" + att).with(v.caller())).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/attachments/" + att).with(qualified().caller())).andExpect(status().isOk());
    }

    private UUID publishedRfiWithAttachment() throws Exception {
        UUID rfi = newRfiWithSurvey();
        uploadRfiOk(rfi);
        act(rfi, "submit", sme()).andExpect(status().isOk());
        act(rfi, "approve", legal()).andExpect(status().isOk());
        act(rfi, "publish", sme()).andExpect(status().isOk());
        return rfi;
    }

    @Test
    void closedRfi_attachmentsOnlyForVendorsWhoResponded() throws Exception {
        UUID rfi = publishedRfiWithAttachment();
        UUID att = jdbc.queryForObject("select id from attachments where owner_id = ?", UUID.class, rfi);
        TestVendor responded = qualified();
        TestVendor bystander = qualified();
        saveResponse(rfi, responded.caller(), "{\"q1\":\"x\"}").andExpect(status().isOk());
        act(rfi, "close", sme()).andExpect(status().isOk());

        mvc.perform(get("/api/attachments/" + att).with(responded.caller())).andExpect(status().isOk());
        mvc.perform(get("/api/rfis/" + rfi + "/attachments").with(responded.caller())).andExpect(status().isOk());
        mvc.perform(get("/api/attachments/" + att).with(bystander.caller())).andExpect(status().isNotFound());
        mvc.perform(get("/api/rfis/" + rfi + "/attachments").with(bystander.caller())).andExpect(status().isNotFound());
    }

    // ---- response attachments

    @Test
    void vendorUploadsResponseFile_ownerAndStaffDownload_otherVendorsGet404() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        String body = uploadResp(rfi, a.caller(), "My Answer.pdf", "application/pdf", PDF).andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("My Answer.pdf")).andExpect(jsonPath("$.size").value(PDF.length))
                .andExpect(jsonPath("$.contentType").value("application/pdf")).andReturn().getResponse()
                .getContentAsString();
        UUID file = UUID.fromString(json.readTree(body).get("fileId").asText());
        assertThat(jdbc.queryForObject("select storage_path from attachments where id = ?", String.class, file))
                .startsWith("attachments/RESPONSE/" + rfi + "/");

        mvc.perform(get("/api/attachments/" + file).with(a.caller())).andExpect(status().isOk());
        // staff may open a response file only once a SUBMITTED answer refers to it (never via a draft)
        for (RequestPostProcessor staff : List.of(sme(), legal())) {
            mvc.perform(get("/api/attachments/" + file).with(staff)).andExpect(status().isNotFound());
        }
        saveResponse(rfi, a.caller(), "{\"q1\":[{\"name\":\"a.pdf\",\"content\":\"attachment:" + file + "\"}]}")
                .andExpect(status().isOk());
        mvc.perform(get("/api/attachments/" + file).with(sme())).andExpect(status().isNotFound());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(a.caller())).andExpect(status().isOk());
        for (RequestPostProcessor staff : List.of(sme(), otherSme(), legal(), admin())) {
            byte[] got = mvc.perform(get("/api/attachments/" + file).with(staff)).andExpect(status().isOk())
                    .andExpect(header().string("X-Content-Type-Options", "nosniff")).andReturn().getResponse()
                    .getContentAsByteArray();
            assertThat(got).isEqualTo(PDF);
        }
        mvc.perform(get("/api/attachments/" + file).with(b.caller())).andExpect(status().isNotFound());
        mvc.perform(get("/api/attachments/" + file).with(
                newVendor("sub-att-uq2-" + UUID.randomUUID(), "REGISTERED").caller())).andExpect(status().isNotFound());
        assertThat(audits("ATTACHMENT_UPLOADED")).isPositive();
    }

    @Test
    void vendorCannotDownloadAnotherVendorsResponseAttachment_404() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        UUID file = respFile(rfi, a);
        mvc.perform(get("/api/attachments/" + file).with(b.caller())).andExpect(status().isNotFound());
        // not 403: indistinguishable from an id that does not exist
        mvc.perform(get("/api/attachments/" + UUID.randomUUID()).with(b.caller())).andExpect(status().isNotFound());
    }

    @Test
    void responseUpload_onlyForQualifiedVendors_onOpenPublishedRfis() throws Exception {
        UUID published = publishedRfi();
        UUID draft = newRfiWithSurvey();
        TestVendor v = qualified();
        TestVendor unq = newVendor("sub-att-ru-" + UUID.randomUUID(), "DOCS_SUBMITTED");
        uploadResp(published, unq.caller(), "a.pdf", "application/pdf", PDF).andExpect(status().isNotFound());
        uploadResp(draft, v.caller(), "a.pdf", "application/pdf", PDF).andExpect(status().isNotFound());
        uploadResp(UUID.randomUUID(), v.caller(), "a.pdf", "application/pdf", PDF).andExpect(status().isNotFound());
        uploadResp(published, sme(), "a.pdf", "application/pdf", PDF).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/vendor/rfis/" + published + "/response/attachments")
                .file(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF))).andExpect(status().isUnauthorized());

        // deadline passed but not yet auto-closed, and closed
        jdbc.update("update rfis set close_at = now() - interval '1 hour' where id = ?", published);
        uploadResp(published, v.caller(), "a.pdf", "application/pdf", PDF).andExpect(status().isConflict());
        jdbc.update("update rfis set close_at = now() + interval '1 day', status = 'CLOSED' where id = ?", published);
        uploadResp(published, v.caller(), "a.pdf", "application/pdf", PDF).andExpect(status().isConflict());
        assertThat(rows("RESPONSE", published)).isZero();
        assertThat(storedFiles("RESPONSE", published)).isZero();
    }

    @Test
    void perResponseLimits_10Files_and50MBTotal() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        for (int i = 0; i < 10; i++) {
            uploadResp(rfi, v.caller(), "f" + i + ".pdf", "application/pdf", PDF).andExpect(status().isCreated());
        }
        uploadResp(rfi, v.caller(), "x.pdf", "application/pdf", PDF).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A response can have at most 10 files"));
        // another vendor has their own allowance
        uploadResp(rfi, qualified().caller(), "x.pdf", "application/pdf", PDF).andExpect(status().isCreated());

        UUID rfi2 = publishedRfi();
        byte[] big = new byte[25 * 1024 * 1024];
        System.arraycopy(PDF, 0, big, 0, PDF.length);
        uploadResp(rfi2, v.caller(), "a.pdf", "application/pdf", big).andExpect(status().isCreated());
        uploadResp(rfi2, v.caller(), "b.pdf", "application/pdf", big).andExpect(status().isCreated());
        uploadResp(rfi2, v.caller(), "c.pdf", "application/pdf", PDF).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A response can have at most 50 MB of files in total"));
        assertThat(rows("RESPONSE", rfi2)).isEqualTo(2);
    }

    @Test
    void responseSave_referencesToOthersFiles_400() throws Exception {
        UUID rfi = publishedRfi();
        UUID otherRfi = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        UUID mine = respFile(rfi, a);
        UUID theirs = respFile(rfi, b);
        UUID mineElsewhere = respFile(otherRfi, a);
        UUID rfiFile = jdbc.queryForObject("insert into attachments (id, owner_type, owner_id, original_name, storage_path, "
                + "content_type, size_bytes, uploaded_by, created_at) values (gen_random_uuid(), 'RFI', ?, 'x.pdf', "
                + "'attachments/RFI/x/y', 'application/pdf', 1, ?, now()) returning id", UUID.class, rfi, a.userId());

        String own = "{\"q1\":[{\"name\":\"answer.pdf\",\"type\":\"application/pdf\",\"content\":\"attachment:" + mine + "\"}]}";
        saveResponse(rfi, a.caller(), own).andExpect(status().isOk());
        saveResponse(rfi, a.caller(), "{\"q1\":[{\"name\":\"x\",\"content\":\"attachment:" + theirs + "\"}]}")
                .andExpect(status().isBadRequest());
        saveResponse(rfi, a.caller(), "{\"q1\":[{\"name\":\"x\",\"content\":\"attachment:" + UUID.randomUUID() + "\"}]}")
                .andExpect(status().isBadRequest());
        saveResponse(rfi, a.caller(), "{\"q1\":[{\"name\":\"x\",\"content\":\"attachment:" + mineElsewhere + "\"}]}")
                .andExpect(status().isBadRequest());
        saveResponse(rfi, a.caller(), "{\"q1\":[{\"name\":\"x\",\"content\":\"attachment:" + rfiFile + "\"}]}")
                .andExpect(status().isBadRequest());
        // one good and one foreign reference in the same save still fails; nothing is changed
        saveResponse(rfi, a.caller(), "{\"q1\":[{\"content\":\"attachment:" + mine + "\"},{\"content\":\"attachment:"
                + theirs.toString().toUpperCase() + "\"}]}").andExpect(status().isBadRequest());
        String stored = jdbc.queryForObject("select draft_json::text from rfi_responses where rfi_id = ?", String.class, rfi);
        assertThat(stored).contains(mine.toString()).doesNotContain(theirs.toString());
        // plain text that merely resembles a reference but is no uuid is just text
        saveResponse(rfi, a.caller(), "{\"q1\":\"see attachment:notes\"}").andExpect(status().isOk());
    }

    // ---- storage consistency

    @Test
    void orphanFileIsRemoved_whenTheDatabaseTransactionRollsBack() throws Exception {
        UUID rfi = newRfi();
        UUID userId = users.findByKeycloakSub("sub-wf-sme").orElseThrow().getId();
        CurrentUser me = new CurrentUser(userId, "sub-wf-sme@example.com", Set.of("sme_role"));
        MockMultipartFile file = new MockMultipartFile("file", "a.pdf", "application/pdf", PDF);
        tx.execute(status -> {
            attachmentService.uploadToRfi(me, rfi, file);
            assertThat(storedFiles("RFI", rfi)).as("written inside the transaction").isEqualTo(1);
            status.setRollbackOnly();
            return null;
        });
        assertThat(rows("RFI", rfi)).isZero();
        assertThat(storedFiles("RFI", rfi)).as("orphan removed after rollback").isZero();
        // and a committed upload keeps its file
        attachmentService.uploadToRfi(me, rfi, file);
        assertThat(storedFiles("RFI", rfi)).isEqualTo(1);
    }

    @Test
    void failedWrite_leavesNoPartialFile() throws Exception {
        MockMultipartFile broken = new MockMultipartFile("file", "a.pdf", "application/pdf", PDF) {
            @Override
            public java.io.InputStream getInputStream() {
                return new java.io.InputStream() {
                    int n;
                    @Override
                    public int read() throws IOException {
                        if (n++ < 5) {
                            return 'a';
                        }
                        throw new IOException("disk gone");
                    }
                };
            }
        };
        String dir = "attachments/RFI/partial-" + UUID.randomUUID();
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> storage.save(dir, broken));
        Path d = Path.of(storageDir).toAbsolutePath().normalize().resolve(dir);
        try (Stream<Path> s = Files.list(d)) {
            assertThat(s.count()).isZero();
        }
    }

    @Test
    void storageRejectsDirectoryEscapes() {
        MockMultipartFile f = new MockMultipartFile("file", "a.pdf", "application/pdf", PDF);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> storage.save("../escape", f));
    }

    // ---- vendor deletion of response files

    private ResultActions deleteResp(UUID rfi, RequestPostProcessor who, UUID file) throws Exception {
        return mvc.perform(delete("/api/vendor/rfis/" + rfi + "/response/attachments/" + file).with(who));
    }

    @Test
    void vendorDeletesOwnUnreferencedFile_andQuotaIsFreed() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        UUID first = null;
        for (int i = 0; i < 10; i++) {
            UUID f = respFile(rfi, v);
            if (first == null) {
                first = f;
            }
        }
        uploadResp(rfi, v.caller(), "x.pdf", "application/pdf", PDF).andExpect(status().isBadRequest());
        String path = jdbc.queryForObject("select storage_path from attachments where id = ?", String.class, first);
        Path file = Path.of(storageDir).toAbsolutePath().normalize().resolve(path);
        assertThat(file).exists();

        deleteResp(rfi, v.caller(), first).andExpect(status().isNoContent());
        assertThat(file).doesNotExist();
        assertThat(rows("RESPONSE", rfi)).isEqualTo(9);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'ATTACHMENT_DELETED' "
                + "and entity_id = ? and actor_id = ?", Integer.class, first.toString(), v.userId())).isEqualTo(1);
        uploadResp(rfi, v.caller(), "again.pdf", "application/pdf", PDF).andExpect(status().isCreated());
        deleteResp(rfi, v.caller(), first).andExpect(status().isNotFound());
    }

    @Test
    void referencedFile_cannotBeDeleted_409_untilTheReferenceIsSavedAway() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        UUID f = respFile(rfi, v);
        saveResponse(rfi, v.caller(), "{\"q1\":[{\"name\":\"a.pdf\",\"content\":\"attachment:" + f + "\"}]}")
                .andExpect(status().isOk());
        deleteResp(rfi, v.caller(), f).andExpect(status().isConflict());
        assertThat(rows("RESPONSE", rfi)).isEqualTo(1);
        saveResponse(rfi, v.caller(), "{\"q1\":[]}").andExpect(status().isOk());
        deleteResp(rfi, v.caller(), f).andExpect(status().isNoContent());
    }

    @Test
    void deleteResponseFile_otherVendorsOrRfiOrUnknownFile_404() throws Exception {
        UUID rfi = publishedRfiWithAttachment();
        UUID rfiFile = jdbc.queryForObject("select id from attachments where owner_id = ?", UUID.class, rfi);
        TestVendor a = qualified();
        TestVendor b = qualified();
        UUID mine = respFile(rfi, a);
        deleteResp(rfi, b.caller(), mine).andExpect(status().isNotFound());
        deleteResp(rfi, a.caller(), rfiFile).andExpect(status().isNotFound());
        deleteResp(rfi, a.caller(), UUID.randomUUID()).andExpect(status().isNotFound());
        deleteResp(UUID.randomUUID(), a.caller(), mine).andExpect(status().isNotFound());
        deleteResp(publishedRfi(), a.caller(), mine).andExpect(status().isNotFound()); // wrong RFI for that file
        deleteResp(rfi, newVendor("sub-att-del-uq-" + UUID.randomUUID(), "DOCS_SUBMITTED").caller(), mine)
                .andExpect(status().isNotFound());
        deleteResp(rfi, sme(), mine).andExpect(status().isForbidden());
        mvc.perform(delete("/api/vendor/rfis/" + rfi + "/response/attachments/" + mine)).andExpect(status().isUnauthorized());
        assertThat(rows("RESPONSE", rfi)).isEqualTo(1);
    }

    @Test
    void deleteResponseFile_notWhenRfiIsClosedOrPastDeadline() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        UUID f = respFile(rfi, v);
        jdbc.update("update rfis set close_at = now() - interval '1 hour' where id = ?", rfi);
        deleteResp(rfi, v.caller(), f).andExpect(status().isConflict());
        jdbc.update("update rfis set close_at = now() + interval '1 day', status = 'CLOSED' where id = ?", rfi);
        deleteResp(rfi, v.caller(), f).andExpect(status().isConflict());
        jdbc.update("update rfis set status = 'DRAFT' where id = ?", rfi);
        deleteResp(rfi, v.caller(), f).andExpect(status().isNotFound());
        assertThat(rows("RESPONSE", rfi)).isEqualTo(1);
    }

    // ---- file-shaped answers

    @Test
    void responseSave_fileShapedAnswersMustBeExactAttachmentReferences() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        UUID mine = respFile(rfi, v);
        for (String content : new String[] {"\"data:application/pdf;base64,AAAA\"", "\"http://evil.example/x\"",
                "\"https://evil.example/x\"", "\"attachment:" + mine + "/../x\"", "\"x attachment:" + mine + "\"",
                "\"\"", "42", "null", "{\"a\":1}"}) {
            saveResponse(rfi, v.caller(), "{\"q1\":[{\"name\":\"a.pdf\",\"type\":\"application/pdf\",\"content\":" + content + "}]}")
                    .andExpect(status().isBadRequest());
            // also when nested (dynamic panel) and when only a type is present
            saveResponse(rfi, v.caller(), "{\"p\":[{\"q\":{\"type\":\"x\",\"content\":" + content + "}}]}")
                    .andExpect(status().isBadRequest());
        }
        saveResponse(rfi, v.caller(), "{\"q1\":[{\"name\":\"a.pdf\",\"type\":\"application/pdf\",\"content\":\"attachment:"
                + mine.toString().toUpperCase() + "\"}]}").andExpect(status().isOk());
        // objects that are not file-shaped are untouched
        saveResponse(rfi, v.caller(), "{\"q1\":{\"content\":\"free text\"},\"q2\":{\"name\":\"n\"}}")
                .andExpect(status().isOk());
    }
}
