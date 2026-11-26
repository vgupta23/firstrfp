package com.rfiportal.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.rfi.RfiVersion;
import com.rfiportal.rfi.RfiVersionRepository;
import com.rfiportal.rfi.WorkflowTestSupport;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class ResponseExportTest extends WorkflowTestSupport {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final Instant T0 = Instant.parse("2026-03-01T10:00:00Z");

    @Autowired SubmittedResponseRepository responses;
    @Autowired RfiVersionRepository versions;
    @Autowired ResponseExportService exportService;

    // ---- helpers

    private static String survey(String... questions) {
        return "{\"pages\":[{\"name\":\"p\",\"elements\":[" + String.join(",", questions) + "]}]}";
    }

    private static String q(String name, String title) {
        return "{\"type\":\"text\",\"name\":\"" + name + "\"" + (title == null ? "" : ",\"title\":\"" + title + "\"") + "}";
    }

    private static String q(String name, String title, String type) {
        return "{\"type\":\"" + type + "\",\"name\":\"" + name + "\",\"title\":\"" + title + "\"}";
    }

    private UUID rfiWith(String survey) throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), survey).andExpect(status().isOk());
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        act(id, "publish", sme()).andExpect(status().isOk());
        return id;
    }

    private UUID versionId(UUID rfi, int no) {
        return versions.findByRfiIdOrderByVersionNoAsc(rfi).stream().filter(v -> v.getVersionNo() == no)
                .findFirst().orElseThrow().getId();
    }

    private UUID addVersion(UUID rfi, int no, String survey) {
        RfiVersion v1 = versions.findByRfiIdOrderByVersionNoAsc(rfi).get(0);
        return versions.saveAndFlush(new RfiVersion(rfi, no, survey, v1.getApprovedBy(), T0)).getId();
    }

    /** A vendor with a submitted response (answers) at the given time. */
    private UUID submitted(UUID rfi, UUID version, String legalName, String answers, Instant at) {
        TestVendor v = newVendor("sub-exp-" + UUID.randomUUID(), "QUALIFIED");
        jdbc.update("update vendors set company_name = ? where id = ?", legalName, v.vendorId());
        SubmittedResponse r = new SubmittedResponse(rfi, version, v.vendorId(), answers, at);
        r.submit(at);
        responses.saveAndFlush(r);
        return v.vendorId();
    }

    private MockHttpServletResponse export(UUID rfi, String format, RequestPostProcessor who, int expected) throws Exception {
        MockHttpServletResponse res = mvc.perform(get("/api/rfis/" + rfi + "/responses/export").param("format", format).with(who))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return res;
    }

    private List<List<String>> csv(UUID rfi) throws Exception {
        byte[] b = export(rfi, "csv", sme(), 200).getContentAsByteArray();
        return parseCsv(new String(b, StandardCharsets.UTF_8));
    }

    private List<List<String>> xlsx(UUID rfi) throws Exception {
        byte[] b = export(rfi, "xlsx", sme(), 200).getContentAsByteArray();
        List<List<String>> out = new ArrayList<>();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(b))) {
            Sheet sheet = wb.getSheetAt(0);
            for (Row row : sheet) {
                List<String> cells = new ArrayList<>();
                for (int i = 0; i < row.getLastCellNum(); i++) {
                    var c = row.getCell(i);
                    cells.add(c == null ? "" : c.getStringCellValue());
                }
                out.add(cells);
            }
        }
        return out;
    }

    /** Minimal RFC 4180 parser; expects CRLF row ends and strips a leading BOM. */
    static List<List<String>> parseCsv(String s) {
        if (s.startsWith("\uFEFF")) {
            s = s.substring(1);
        }
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '"') { cell.append('"'); i++; } else { quoted = false; }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(cell.toString()); cell.setLength(0);
            } else if (c == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') {
                row.add(cell.toString()); cell.setLength(0); rows.add(row); row = new ArrayList<>(); i++;
            } else {
                cell.append(c);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString()); rows.add(row);
        }
        return rows;
    }

    private static String cell(List<List<String>> table, String header, int row) {
        int col = table.get(0).indexOf(header);
        assertThat(col).as("column " + header + " in " + table.get(0)).isGreaterThanOrEqualTo(0);
        return table.get(row).get(col);
    }

    private int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    // ---- rows

    @Test
    void csv_hasOneRowPerSubmittedVendor_andExcludesDraftsAndWithdrawn() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        UUID v1 = versionId(rfi, 1);
        submitted(rfi, v1, "Bravo Ltd", "{\"q1\":\"b-answer\"}", T0.plusSeconds(60));
        submitted(rfi, v1, "Alpha Ltd", "{\"q1\":\"a-answer\"}", T0);
        // a draft-only response
        TestVendor d = newVendor("sub-exp-d-" + UUID.randomUUID(), "QUALIFIED");
        responses.saveAndFlush(new SubmittedResponse(rfi, v1, d.vendorId(), "{\"q1\":\"DRAFT-ONLY-SECRET\"}", T0));
        // a withdrawn one
        TestVendor w = newVendor("sub-exp-w-" + UUID.randomUUID(), "QUALIFIED");
        SubmittedResponse wr = new SubmittedResponse(rfi, v1, w.vendorId(), "{\"q1\":\"WITHDRAWN-SECRET\"}", T0);
        wr.submit(T0);
        wr.withdraw(T0);
        responses.saveAndFlush(wr);
        // a submitted one with a newer, unsubmitted draft
        UUID ev = submitted(rfi, v1, "Echo Ltd", "{\"q1\":\"submitted-text\"}", T0.plusSeconds(120));
        SubmittedResponse er = responses.findByRfiIdAndVendorId(rfi, ev).orElseThrow();
        er.saveDraft("{\"q1\":\"NEWER-DRAFT-SECRET\"}", T0.plusSeconds(200));
        responses.saveAndFlush(er);

        byte[] raw = export(rfi, "csv", sme(), 200).getContentAsByteArray();
        String text = new String(raw, StandardCharsets.UTF_8);
        assertThat(text).doesNotContain("DRAFT-ONLY-SECRET", "WITHDRAWN-SECRET", "NEWER-DRAFT-SECRET");
        List<List<String>> t = parseCsv(text);
        assertThat(t.get(0)).containsExactly("Vendor", "Submitted at (UTC)", "Response version", "One");
        assertThat(t).hasSize(4);
        assertThat(t.get(1)).containsExactly("Alpha Ltd", "2026-03-01 10:00:00", "1", "a-answer");
        assertThat(t.get(2).get(0)).isEqualTo("Bravo Ltd");
        assertThat(t.get(3)).containsExactly("Echo Ltd", "2026-03-01 10:02:00", "1", "submitted-text");
    }

    @Test
    void sameSubmittedAt_isOrderedByVendorName() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        UUID v1 = versionId(rfi, 1);
        submitted(rfi, v1, "Zed", "{}", T0);
        submitted(rfi, v1, "Abe", "{}", T0);
        List<List<String>> t = csv(rfi);
        assertThat(t.get(1).get(0)).isEqualTo("Abe");
        assertThat(t.get(2).get(0)).isEqualTo("Zed");
    }

    @Test
    void xlsx_hasSameRowsAndColumnsAsCsv() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One"), q("q2", "Two")));
        UUID v1 = versionId(rfi, 1);
        submitted(rfi, v1, "Alpha", "{\"q1\":\"a\",\"q2\":\"12345678901234567890\"}", T0);
        submitted(rfi, v1, "Bravo", "{\"q1\":\"b\"}", T0.plusSeconds(5));
        assertThat(xlsx(rfi)).isEqualTo(csv(rfi));
        assertThat(xlsx(rfi).get(1).get(4)).isEqualTo("12345678901234567890");
    }

    @Test
    void xlsx_isStreamedWithBoldFrozenHeader() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{\"q1\":\"a\"}", T0);
        byte[] b = export(rfi, "xlsx", sme(), 200).getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(b))) {
            Sheet s = wb.getSheetAt(0);
            assertThat(wb.getFontAt(s.getRow(0).getCell(0).getCellStyle().getFontIndex()).getBold()).isTrue();
            assertThat(s.getPaneInformation()).isNotNull();
            assertThat(s.getPaneInformation().isFreezePane()).isTrue();
            assertThat(s.getPaneInformation().getHorizontalSplitPosition()).isEqualTo((short) 1);
        }
    }

    // ---- injection defence

    @Test
    void cellStartingWithDangerousPrefix_isNeutralised_inCsvAndXlsx() throws Exception {
        UUID rfi = rfiWith(survey(q("a", "A"), q("b", "B"), q("c", "C"), q("d", "D"), q("e", "E"), q("f", "F"), q("g", "G"),
                q("h", "H"), q("i", "I")));
        submitted(rfi, versionId(rfi, 1), "Alpha",
                "{\"a\":\"=1+1\",\"b\":\"+SUM(A1)\",\"c\":\"-2+3\",\"d\":\"@SUM(1)\",\"e\":\" =cmd|' /C calc'!A0\","
                        + "\"f\":\"\\t=1\",\"g\":\"\\u200b=1\",\"h\":\"\\u00a0@x\",\"i\":\"safe=1\"}", T0);
        for (List<List<String>> t : List.of(csv(rfi), xlsx(rfi))) {
            assertThat(cell(t, "A", 1)).isEqualTo("'=1+1");
            assertThat(cell(t, "B", 1)).isEqualTo("'+SUM(A1)");
            assertThat(cell(t, "C", 1)).isEqualTo("'-2+3");
            assertThat(cell(t, "D", 1)).isEqualTo("'@SUM(1)");
            assertThat(cell(t, "E", 1)).isEqualTo("' =cmd|' /C calc'!A0");
            assertThat(cell(t, "F", 1)).startsWith("'").contains("=1");
            assertThat(cell(t, "G", 1)).startsWith("'").endsWith("=1");
            assertThat(cell(t, "H", 1)).startsWith("'").endsWith("@x");
            assertThat(cell(t, "I", 1)).isEqualTo("safe=1");
        }
    }

    @Test
    void negativeNumberAnswer_isQuotedAsText() throws Exception {
        UUID rfi = rfiWith(survey(q("n", "N")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{\"n\":-5}", T0);
        assertThat(cell(csv(rfi), "N", 1)).isEqualTo("'-5");
    }

    @Test
    void vendorLegalNameFormula_isNeutralised() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        submitted(rfi, versionId(rfi, 1), "=HYPERLINK(\"http://evil\",\"x\")", "{}", T0);
        assertThat(csv(rfi).get(1).get(0)).isEqualTo("'=HYPERLINK(\"http://evil\",\"x\")");
        assertThat(xlsx(rfi).get(1).get(0)).isEqualTo("'=HYPERLINK(\"http://evil\",\"x\")");
    }

    @Test
    void headerStartingWithFormula_isNeutralised() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "=EVIL()")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{}", T0);
        assertThat(csv(rfi).get(0).get(3)).isEqualTo("'=EVIL()");
    }

    @Test
    void fileNameFormula_isNeutralised() throws Exception {
        UUID rfi = rfiWith(survey(q("f", "F", "file")));
        submitted(rfi, versionId(rfi, 1), "Alpha",
                "{\"f\":[{\"name\":\"=evil.xlsx\",\"type\":\"x\",\"content\":\"attachment:" + UUID.randomUUID() + "\"}]}", T0);
        assertThat(cell(csv(rfi), "F", 1)).isEqualTo("'=evil.xlsx");
    }

    @Test
    void cellSanitizer_unit() {
        assertThat(CellSanitizer.safe(null)).isEmpty();
        assertThat(CellSanitizer.safe("plain")).isEqualTo("plain");
        assertThat(CellSanitizer.safe("a\u0000b\u0001c\u000bd")).isEqualTo("abcd");
        assertThat(CellSanitizer.safe("keep\ttab\nnewline")).isEqualTo("keep\ttab\nnewline");
        assertThat(CellSanitizer.safe("\r=1")).isEqualTo("'=1");
        assertThat(CellSanitizer.safe("\ufeff=1")).startsWith("'");
        assertThat(CellSanitizer.safe("ok\uFFFE\uFFFF\ud800x")).isEqualTo("okx");
        assertThat(CellSanitizer.safe("emoji \uD83D\uDE00")).isEqualTo("emoji \uD83D\uDE00");
    }

    @Test
    void removableCharsBeforeLeader_cannotBypassNeutralisation_inCsvAndXlsx() throws Exception {
        String[] prefixes = {"\uFFFF", "\uFFFE", "\u180E", "\u200B\uFFFF\t", "\uFEFF\uFFFE ", "\uFFFF\u180E\u200B"};
        String[] leaders = {"=1+1", "+1", "-1", "@A1"};
        for (String pre : prefixes) {
            for (String lead : leaders) {
                String bad = pre + lead;
                String quoted = json.writeValueAsString(bad);
                String titled = "{\"type\":\"text\",\"name\":\"a\",\"title\":" + quoted + "}";
                UUID rfi = rfiWith(survey(titled, q("b", "B")));
                submitted(rfi, versionId(rfi, 1), bad, "{\"b\":" + quoted + "}", T0);
                for (List<List<String>> t : List.of(csv(rfi), xlsx(rfi))) {
                    assertInert(t.get(1).get(0));
                    assertInert(t.get(0).get(3));
                    assertInert(t.get(1).get(4));
                    assertThat(t.get(1).get(0)).startsWith("'");
                    assertThat(t.get(0).get(3)).startsWith("'");
                    assertThat(t.get(1).get(4)).startsWith("'");
                }
            }
        }
    }

    private static void assertInert(String out) {
        if (out.startsWith("'")) {
            return;
        }
        int i = 0;
        while (i < out.length() && (Character.isWhitespace(out.charAt(i)) || Character.isSpaceChar(out.charAt(i))
                || Character.isISOControl(out.charAt(i)) || "\uFEFF\u00AD\u180E\u061C".indexOf(out.charAt(i)) >= 0
                || (out.charAt(i) >= '\u200B' && out.charAt(i) <= '\u200F')
                || (out.charAt(i) >= '\u2060' && out.charAt(i) <= '\u2064'))) {
            i++;
        }
        assertThat(i < out.length() ? "=+-@".indexOf(out.charAt(i)) : -1).as("emitted: " + out).isNegative();
        assertThat(out.isEmpty() || (out.charAt(0) != '\t' && out.charAt(0) != '\r')).isTrue();
    }

    @Test
    void cellSanitizer_propertyOverRemovableSet() {
        List<Character> removable = new ArrayList<>(List.of('\uFFFE', '\uFFFF', '\u0000', '\u0001', '\u001F', '\u007F', '\u0085', '\uD800', '\uDC00', '\u180E'));
        String[] leaders = {"=", "+", "-", "@"};
        for (char r : removable) {
            for (char r2 : removable) {
                for (String l : leaders) {
                    String out = CellSanitizer.safe("" + r + r2 + l + "cmd");
                    assertInert(out);
                    assertThat(CellSanitizer.cell("" + r + l + "x")).satisfies(ResponseExportTest::assertInert);
                }
            }
        }
        assertThat(CellSanitizer.safe("\uFFFF=HYPERLINK(1)")).isEqualTo("'=HYPERLINK(1)");
        assertThat(CellSanitizer.safe("\uFFFE+1")).isEqualTo("'+1");
        assertThat(CellSanitizer.safe("\uD800=1")).isEqualTo("'=1");
        assertThat(CellSanitizer.cell("=" + "x".repeat(40_000))).startsWith("'=").hasSize(32_000);
    }

    @Test
    void xmlInvalidCharacters_areStrippedForXlsx() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        submitted(rfi, versionId(rfi, 1), "Alp\u0001ha", "{\"q1\":\"a\\u0001b\\u0008c\\u001fd\"}", T0);
        assertThat(xlsx(rfi).get(1)).contains("Alpha", "abcd");
        assertThat(csv(rfi).get(1)).contains("Alpha", "abcd");
    }

    // ---- rendering

    @Test
    void multiValueAnswerJoined() throws Exception {
        UUID rfi = rfiWith(survey(q("c", "Colours", "checkbox")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{\"c\":[\"red\",\"green\",\"blue\"]}", T0);
        assertThat(cell(csv(rfi), "Colours", 1)).isEqualTo("red; green; blue");
    }

    @Test
    void numbersAndBooleansRenderedAsText() throws Exception {
        UUID rfi = rfiWith(survey(q("n", "N"), q("b", "B"), q("d", "D")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{\"n\":42.5,\"b\":true,\"d\":\"2026-01-02\"}", T0);
        List<List<String>> t = csv(rfi);
        assertThat(cell(t, "N", 1)).isEqualTo("42.5");
        assertThat(cell(t, "B", 1)).isEqualTo("true");
        assertThat(cell(t, "D", 1)).isEqualTo("2026-01-02");
    }

    @Test
    void objectAnswersRenderDeterministically() throws Exception {
        UUID rfi = rfiWith(survey(q("m", "Matrix", "matrix"), q("p", "Rows", "paneldynamic")));
        String a = "{\"m\":{\"zeta\":\"x\",\"alpha\":\"y\"},\"p\":[{\"b\":2,\"a\":\"one\"},{\"a\":\"two\"}]}";
        String b = "{\"m\":{\"alpha\":\"y\",\"zeta\":\"x\"},\"p\":[{\"a\":\"one\",\"b\":2},{\"a\":\"two\"}]}";
        submitted(rfi, versionId(rfi, 1), "Alpha", a, T0);
        submitted(rfi, versionId(rfi, 1), "Bravo", b, T0.plusSeconds(1));
        List<List<String>> t = csv(rfi);
        assertThat(cell(t, "Matrix", 1)).isEqualTo("alpha: y; zeta: x");
        assertThat(cell(t, "Matrix", 2)).isEqualTo(cell(t, "Matrix", 1));
        assertThat(cell(t, "Rows", 1)).isEqualTo("{a: one; b: 2}; {a: two}");
        assertThat(cell(t, "Rows", 2)).isEqualTo(cell(t, "Rows", 1));
    }

    @Test
    void fileAnswer_showsNameOnly_noAttachmentIds() throws Exception {
        UUID rfi = rfiWith(survey(q("f", "Files", "file")));
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        submitted(rfi, versionId(rfi, 1), "Alpha",
                "{\"f\":[{\"name\":\"cert.pdf\",\"type\":\"application/pdf\",\"content\":\"attachment:" + id1 + "\"},"
                        + "{\"name\":\"b.png\",\"type\":\"image/png\",\"content\":\"attachment:" + id2 + "\"}]}", T0);
        for (byte[] b : List.of(export(rfi, "csv", sme(), 200).getContentAsByteArray(),
                export(rfi, "xlsx", sme(), 200).getContentAsByteArray())) {
            assertThat(new String(b, StandardCharsets.ISO_8859_1)).doesNotContain("attachment:", id1.toString());
        }
        assertThat(cell(csv(rfi), "Files", 1)).isEqualTo("cert.pdf; b.png");
        assertThat(xlsx(rfi).get(1)).contains("cert.pdf; b.png");
    }

    @Test
    void otherComment_isMerged() throws Exception {
        UUID rfi = rfiWith(survey(q("c", "Choice", "radiogroup"), q("d", "Plain")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{\"c\":\"other\",\"c-Comment\":\"something else\",\"d\":\"x\"}", T0);
        submitted(rfi, versionId(rfi, 1), "Bravo", "{\"c\":\"A\"}", T0.plusSeconds(1));
        List<List<String>> t = csv(rfi);
        assertThat(cell(t, "Choice", 1)).isEqualTo("other (other: something else)");
        assertThat(cell(t, "Choice", 2)).isEqualTo("A");
        assertThat(cell(t, "Plain", 2)).isEmpty();
        assertThat(t.get(0)).doesNotContain("c-Comment");
    }

    @Test
    void longCell_isTruncatedAt32000() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{\"q1\":\"" + "x".repeat(40_000) + "\"}", T0);
        for (List<List<String>> t : List.of(csv(rfi), xlsx(rfi))) {
            String v = t.get(1).get(3);
            assertThat(v).hasSize(32_000).endsWith("… [truncated]").startsWith("xxxx");
        }
    }

    // ---- columns across versions

    @Test
    void columnsAreTheUnionAcrossVersions_andRenamedTitlesDisambiguated() throws Exception {
        UUID rfi = rfiWith(survey(q("a", "Alpha"), q("only1", "Only V1"), q("r", "Old Title")));
        UUID v1 = versionId(rfi, 1);
        UUID v2 = addVersion(rfi, 2, survey(q("a", "Alpha"), q("only2", "Only V2"), q("r", "New Title")));
        submitted(rfi, v2, "Second", "{\"a\":\"a2\",\"only2\":\"o2\",\"r\":\"r2\"}", T0.plusSeconds(10));
        submitted(rfi, v1, "First", "{\"a\":\"a1\",\"only1\":\"o1\",\"r\":\"r1\"}", T0);
        List<List<String>> t = csv(rfi);
        assertThat(t.get(0)).containsExactly("Vendor", "Submitted at (UTC)", "Response version",
                "Alpha", "Only V1", "Old Title [r]", "Only V2");
        assertThat(t.get(1)).containsExactly("First", "2026-03-01 10:00:00", "1", "a1", "o1", "r1", "");
        assertThat(t.get(2)).containsExactly("Second", "2026-03-01 10:00:10", "2", "a2", "", "r2", "o2");
        assertThat(xlsx(rfi)).isEqualTo(t);
    }

    @Test
    void unusedVersionQuestions_areNotColumns() throws Exception {
        UUID rfi = rfiWith(survey(q("a", "Alpha")));
        addVersion(rfi, 2, survey(q("a", "Alpha"), q("zz", "Never Answered Version")));
        submitted(rfi, versionId(rfi, 1), "First", "{\"a\":\"x\"}", T0);
        assertThat(csv(rfi).get(0)).containsExactly("Vendor", "Submitted at (UTC)", "Response version", "Alpha");
    }

    @Test
    void duplicateTitles_areDisambiguatedWithName() throws Exception {
        UUID rfi = rfiWith(survey(q("a", "Same"), q("b", "Same"), q("c", null)));
        submitted(rfi, versionId(rfi, 1), "First", "{\"a\":\"1\",\"b\":\"2\",\"c\":\"3\"}", T0);
        assertThat(csv(rfi).get(0)).containsExactly("Vendor", "Submitted at (UTC)", "Response version",
                "Same [a]", "Same [b]", "c");
    }

    @Test
    void nestedPanelQuestions_areColumns() throws Exception {
        UUID rfi = rfiWith("{\"pages\":[{\"name\":\"p\",\"elements\":[{\"type\":\"panel\",\"name\":\"pn\",\"elements\":["
                + q("inner", "Inner") + "]},{\"type\":\"html\",\"name\":\"h\"}]}]}");
        submitted(rfi, versionId(rfi, 1), "First", "{\"inner\":\"deep\"}", T0);
        List<List<String>> t = csv(rfi);
        assertThat(t.get(0)).containsExactly("Vendor", "Submitted at (UTC)", "Response version", "Inner");
        assertThat(t.get(1).get(3)).isEqualTo("deep");
    }

    // ---- limits

    @Test
    void tooManyResponses_is409() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        for (int i = 0; i < 3; i++) {
            submitted(rfi, versionId(rfi, 1), "V" + i, "{}", T0.plusSeconds(i));
        }
        Object target = AopUtils.isAopProxy(exportService)
                ? org.springframework.test.util.AopTestUtils.getTargetObject(exportService) : exportService;
        Object old = ReflectionTestUtils.getField(target, "maxRows");
        ReflectionTestUtils.setField(target, "maxRows", 2);
        try {
            MockHttpServletResponse res = export(rfi, "csv", sme(), 409);
            assertThat(res.getContentAsString()).contains("Too many responses to export at once");
        } finally {
            ReflectionTestUtils.setField(target, "maxRows", old);
        }
    }

    // ---- access

    @Test
    void rolesAndStatusMatrix() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{}", T0);
        export(rfi, "csv", sme(), 200);
        export(rfi, "csv", otherSme(), 200);
        export(rfi, "xlsx", legal(), 200);
        export(rfi, "csv", admin(), 200);
        export(rfi, "csv", newVendor("sub-exp-vendor-" + UUID.randomUUID(), "QUALIFIED").caller(), 403);
        mvc.perform(get("/api/rfis/" + rfi + "/responses/export").param("format", "csv")).andExpect(status().isUnauthorized());
        export(UUID.randomUUID(), "csv", sme(), 404);
        export(rfi, "pdf", sme(), 400);
        export(rfi, "", sme(), 400);
        mvc.perform(get("/api/rfis/" + rfi + "/responses/export").with(sme())).andExpect(status().isBadRequest());
    }

    @Test
    void headersAreSafe() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{}", T0);
        String number = jdbc.queryForObject("select rfi_number from rfis where id = ?", String.class, rfi);
        String today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);

        MockHttpServletResponse csv = export(rfi, "csv", sme(), 200);
        assertThat(csv.getContentType()).isEqualTo("text/csv;charset=UTF-8");
        assertThat(csv.getHeader(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"" + number + "-responses-" + today + ".csv\"");
        assertThat(csv.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(csv.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");

        MockHttpServletResponse x = export(rfi, "xlsx", sme(), 200);
        assertThat(x.getContentType()).isEqualTo(XLSX);
        assertThat(x.getHeader(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"" + number + "-responses-" + today + ".xlsx\"");
        assertThat(x.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(x.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
    }

    // ---- CSV format

    @Test
    void csv_hasBom_crlf_andRfc4180Quoting() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One, \\\"quoted\\\"")));
        submitted(rfi, versionId(rfi, 1), "Smith, \"Jones\" & Co", "{\"q1\":\"line1\\nline2, more \\\"x\\\"\"}", T0);
        byte[] raw = export(rfi, "csv", sme(), 200).getContentAsByteArray();
        assertThat(raw[0] & 0xff).isEqualTo(0xEF);
        assertThat(raw[1] & 0xff).isEqualTo(0xBB);
        assertThat(raw[2] & 0xff).isEqualTo(0xBF);
        String text = new String(raw, StandardCharsets.UTF_8);
        assertThat(text).endsWith("\r\n").contains("\"Smith, \"\"Jones\"\" & Co\"");
        assertThat(text.replace("line1\nline2", "")).doesNotContain("\n\n");
        List<List<String>> t = parseCsv(text);
        assertThat(t).hasSize(2);
        assertThat(t.get(0).get(3)).isEqualTo("One, \"quoted\"");
        assertThat(t.get(1).get(0)).isEqualTo("Smith, \"Jones\" & Co");
        assertThat(t.get(1).get(3)).isEqualTo("line1\nline2, more \"x\"");
    }

    // ---- audit and read-only

    @Test
    void exportIsAudited_withActorAndRowCount_andChangesNothing() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        submitted(rfi, versionId(rfi, 1), "Alpha", "{}", T0);
        submitted(rfi, versionId(rfi, 1), "Bravo", "{}", T0.plusSeconds(1));
        int responsesBefore = count("rfi_responses");
        int versionsBefore = count("rfi_versions");
        int rfisBefore = count("rfis");
        int attachmentsBefore = count("attachments");
        String statusBefore = jdbc.queryForObject("select status from rfis where id = ?", String.class, rfi);

        export(rfi, "xlsx", legal(), 200);
        export(rfi, "csv", legal(), 200);

        List<java.util.Map<String, Object>> rows = jdbc.queryForList(
                "select actor_id, entity_type, entity_id, detail::text as detail from audit_log "
                        + "where action = 'RESPONSES_EXPORTED' and entity_id = ? order by seq", rfi.toString());
        assertThat(rows).hasSize(2);
        UUID legalUser = jdbc.queryForObject("select id from users where keycloak_sub = 'sub-wf-legal'", UUID.class);
        assertThat(rows.get(0).get("actor_id")).isEqualTo(legalUser);
        assertThat(rows.get(0).get("entity_type")).isEqualTo("RFI");
        JsonNodeHolder d = new JsonNodeHolder(json.readTree((String) rows.get(0).get("detail")));
        assertThat(d.text("rfiId")).isEqualTo(rfi.toString());
        assertThat(d.text("format")).isEqualTo("xlsx");
        assertThat(d.text("rowCount")).isEqualTo("2");
        assertThat(json.readTree((String) rows.get(1).get("detail")).get("format").asText()).isEqualTo("csv");

        assertThat(count("rfi_responses")).isEqualTo(responsesBefore);
        assertThat(count("rfi_versions")).isEqualTo(versionsBefore);
        assertThat(count("rfis")).isEqualTo(rfisBefore);
        assertThat(count("attachments")).isEqualTo(attachmentsBefore);
        assertThat(jdbc.queryForObject("select status from rfis where id = ?", String.class, rfi)).isEqualTo(statusBefore);
    }

    @Test
    void rejectedExports_areNotAudited() throws Exception {
        UUID rfi = rfiWith(survey(q("q1", "One")));
        export(rfi, "pdf", sme(), 400);
        newVendor("sub-exp-v2-" + UUID.randomUUID(), "QUALIFIED");
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'RESPONSES_EXPORTED' and entity_id = ?",
                Integer.class, rfi.toString())).isZero();
    }

    private record JsonNodeHolder(com.fasterxml.jackson.databind.JsonNode n) {
        String text(String f) { return n.get(f).asText(); }
    }
}
