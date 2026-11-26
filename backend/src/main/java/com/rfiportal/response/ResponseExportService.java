package com.rfiportal.response;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.audit.AuditService;
import com.rfiportal.files.FileNames;
import com.rfiportal.response.ResponseDtos.StaffResponse;
import com.rfiportal.rfi.Rfi;
import com.rfiportal.rfi.RfiRepository;
import com.rfiportal.rfi.RfiVersion;
import com.rfiportal.rfi.RfiVersionRepository;
import com.rfiportal.security.CurrentUser;
import com.rfiportal.vendor.Vendor;
import com.rfiportal.vendor.VendorRepository;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.xssf.streaming.SXSSFCell;
import org.apache.poi.xssf.streaming.SXSSFRow;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Exports the SUBMITTED responses of an RFI as CSV or XLSX. The data is read in one read-only transaction (no row
 * locks) and written to a temporary file that is streamed to the caller and deleted when closed; only then is the
 * export audited. Every user-controlled cell goes through {@link CellSanitizer}.
 */
@Service
public class ResponseExportService {

    public enum Format {
        CSV("csv", "text/csv; charset=UTF-8"),
        XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

        final String extension;
        final String contentType;

        Format(String extension, String contentType) {
            this.extension = extension;
            this.contentType = contentType;
        }

        static Format parse(String s) {
            if ("csv".equals(s)) {
                return CSV;
            }
            if ("xlsx".equals(s)) {
                return XLSX;
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "format must be csv or xlsx");
        }
    }

    /** A finished export: the temp file (deleted by whoever streams it), its download name and type. */
    public record Export(Path file, String filename, String contentType, int rowCount) {}

    private record Question(String name, String title) {}

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ResponseExportService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final Pattern ATTACHMENT_REF = Pattern.compile("attachment:[0-9a-fA-F-]{8,}");
    private static final int MAX_DEPTH = 30;
    private static final int MAX_RENDER_DEPTH = 4;
    private static final List<String> FIXED = List.of("Vendor", "Submitted at (UTC)", "Response version");
    private static final int MAX_COLUMNS = 16_000;

    private final RfiRepository rfis;
    private final SubmittedResponseRepository responses;
    private final RfiVersionRepository versions;
    private final VendorRepository vendors;
    private final AuditService audit;
    private final Clock clock;
    private final TransactionTemplate readOnly;
    private volatile int maxRows;

    public ResponseExportService(RfiRepository rfis, SubmittedResponseRepository responses, RfiVersionRepository versions,
            VendorRepository vendors, AuditService audit, Clock clock, PlatformTransactionManager tx,
            @Value("${rfi.export.max-rows:5000}") int maxRows) {
        this.rfis = rfis;
        this.responses = responses;
        this.versions = versions;
        this.vendors = vendors;
        this.audit = audit;
        this.clock = clock;
        this.readOnly = new TransactionTemplate(tx);
        this.readOnly.setReadOnly(true);
        this.maxRows = maxRows;
    }

    /** Role checks are the controller's job. */
    public Export export(CurrentUser me, UUID rfiId, String formatParam) {
        Format format = Format.parse(formatParam);
        Path file = null;
        try {
            file = Files.createTempFile("rfi-export-", "." + format.extension);
            Path target = file;
            Export built = readOnly.execute(status -> build(rfiId, format, target));
            Map<String, Object> detail = new HashMap<>();
            detail.put("rfiId", rfiId.toString());
            detail.put("format", format.extension);
            detail.put("rowCount", built.rowCount());
            audit.record("RFI", rfiId, "RESPONSES_EXPORTED", me.userId(), detail);
            return built;
        } catch (IOException e) {
            deleteQuietly(file);
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            deleteQuietly(file);
            throw e;
        }
    }

    private Export build(UUID rfiId, Format format, Path file) {
        Rfi rfi = rfis.findById(rfiId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found"));
        if (responses.countByRfiIdAndStatus(rfiId, ResponseStatus.SUBMITTED) > maxRows) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Too many responses to export at once");
        }
        List<SubmittedResponse> all = responses.findByRfiIdAndStatusOrderBySubmittedAtAsc(rfiId, ResponseStatus.SUBMITTED);
        Map<UUID, String> names = vendors.findAllById(all.stream().map(SubmittedResponse::getVendorId).toList())
                .stream().collect(Collectors.toMap(Vendor::getId, Vendor::getLegalName));
        List<SubmittedResponse> ordered = new ArrayList<>(all);
        ordered.sort(Comparator.comparing(SubmittedResponse::getSubmittedAt)
                .thenComparing(r -> names.getOrDefault(r.getVendorId(), ""), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(r -> names.getOrDefault(r.getVendorId(), ""))
                .thenComparing(SubmittedResponse::getVendorId));

        Set<UUID> usedVersions = ordered.stream().map(SubmittedResponse::getVersionId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, Integer> versionNo = new HashMap<>();
        // name -> titles seen (first one wins as the header), in first-appearance order over ascending versions
        Map<String, Set<String>> titlesByName = new LinkedHashMap<>();
        for (RfiVersion v : versions.findByRfiIdOrderByVersionNoAsc(rfiId)) {
            if (!usedVersions.contains(v.getId())) {
                continue;
            }
            versionNo.put(v.getId(), v.getVersionNo());
            for (Question qn : questions(v.getSurveyJson())) {
                titlesByName.computeIfAbsent(qn.name(), k -> new LinkedHashSet<>()).add(qn.title());
            }
        }
        List<String> names2 = new ArrayList<>(titlesByName.keySet());
        boolean truncatedColumns = names2.size() > MAX_COLUMNS;
        if (truncatedColumns) {
            log.warn("Response export for RFI {} has {} question columns; only the first {} are exported", rfiId,
                    names2.size(), MAX_COLUMNS);
            names2 = names2.subList(0, MAX_COLUMNS);
        } else if (names2.isEmpty() && !ordered.isEmpty()) {
            log.warn("Response export for RFI {} found no readable question columns", rfiId);
        }
        List<String> header = new ArrayList<>(FIXED);
        header.addAll(headers(names2, titlesByName));
        if (truncatedColumns) {
            header.add("[columns truncated]");
        }

        try (RowSink sink = format == Format.CSV ? new CsvSink(file) : new XlsxSink(file)) {
            sink.header(header.stream().map(CellSanitizer::cell).toList());
            for (SubmittedResponse r : ordered) {
                List<String> row = new ArrayList<>(header.size());
                row.add(names.getOrDefault(r.getVendorId(), ""));
                row.add(r.getSubmittedAt() == null ? "" : AT.format(r.getSubmittedAt()));
                Integer no = versionNo.get(r.getVersionId());
                row.add(no == null ? "" : String.valueOf(no));
                JsonNode answers = parse(r.getSubmittedJson());
                for (String name : names2) {
                    row.add(answerCell(answers, name));
                }
                if (truncatedColumns) {
                    row.add("");
                }
                sink.row(row.stream().map(CellSanitizer::cell).toList());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String filename = FileNames.sanitize(rfi.getRfiNumber() + "-responses-" + DAY.format(clock.instant()) + "." + format.extension);
        return new Export(file, filename, format.contentType, ordered.size());
    }

    // ---- columns

    private static List<String> headers(List<String> orderedNames, Map<String, Set<String>> titlesByName) {
        Map<String, Integer> uses = new HashMap<>();
        FIXED.forEach(f -> uses.merge(f, 1, Integer::sum));
        for (String n : orderedNames) {
            uses.merge(titlesByName.get(n).iterator().next(), 1, Integer::sum);
        }
        List<String> out = new ArrayList<>();
        for (String n : orderedNames) {
            Set<String> titles = titlesByName.get(n);
            String first = titles.iterator().next();
            out.add(titles.size() > 1 || uses.get(first) > 1 ? first + " [" + n + "]" : first);
        }
        return out;
    }

    private static List<Question> questions(String surveyJson) {
        JsonNode survey = parse(surveyJson);
        List<Question> out = new ArrayList<>();
        Set<String> seen = new TreeSet<>();
        walk(survey, out, seen, 0);
        return out;
    }

    private static void walk(JsonNode container, List<Question> out, Set<String> seen, int depth) {
        if (depth > MAX_DEPTH || container == null || !container.isObject()) {
            return;
        }
        for (String key : List.of("pages", "elements")) {
            JsonNode list = container.get(key);
            if (list != null && list.isArray()) {
                for (JsonNode child : list) {
                    if (!child.isObject()) {
                        continue;
                    }
                    if (key.equals("pages") || child.has("elements")) { // a page or a panel
                        walk(child, out, seen, depth + 1);
                        continue;
                    }
                    String name = text(child, "name");
                    String type = text(child, "type");
                    if (name == null || "html".equals(type) || "image".equals(type) || !seen.add(name)) {
                        continue;
                    }
                    String title = title(child);
                    out.add(new Question(name, title != null ? title : name));
                }
            }
        }
    }

    private static String title(JsonNode node) {
        JsonNode t = node.get("title");
        if (t == null) {
            return null;
        }
        if (t.isTextual()) {
            return t.asText().isBlank() ? null : t.asText();
        }
        if (t.isObject()) {
            String d = text(t, "default");
            if (d != null) {
                return d;
            }
            for (JsonNode v : t) {
                if (v.isTextual() && !v.asText().isBlank()) {
                    return v.asText();
                }
            }
        }
        return null;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v != null && v.isTextual() && !v.asText().isBlank() ? v.asText() : null;
    }

    private static JsonNode parse(String json) {
        if (json == null) {
            return MAPPER.createObjectNode();
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    // ---- cell rendering

    private static String answerCell(JsonNode answers, String name) {
        String value = answers == null || !answers.isObject() ? "" : render(answers.get(name), 0);
        JsonNode other = answers == null ? null : answers.get(name + "-Comment");
        String comment = other != null && other.isTextual() && !other.asText().isBlank() ? other.asText() : null;
        String merged = comment == null ? value : (value.isEmpty() ? "" : value + " ") + "(other: " + comment + ")";
        return ATTACHMENT_REF.matcher(merged).replaceAll("[file]");
    }

    /** Deterministic text for an answer: keys sorted, files by name only, nesting capped. */
    static String render(JsonNode v, int depth) {
        if (v == null || v.isNull() || v.isMissingNode()) {
            return "";
        }
        if (v.isTextual()) {
            return v.asText();
        }
        if (v.isValueNode()) {
            return v.asText();
        }
        if (depth >= MAX_RENDER_DEPTH) {
            return "…";
        }
        if (v.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode e : v) {
                String s = render(e, depth + 1);
                if (e.isObject() && !isFile(e)) {
                    s = "{" + s + "}";
                }
                parts.add(s);
            }
            return String.join("; ", parts);
        }
        if (isFile(v)) {
            return FileNames.sanitize(v.get("name") != null && v.get("name").isTextual() ? v.get("name").asText() : "");
        }
        List<String> keys = new ArrayList<>();
        v.fieldNames().forEachRemaining(keys::add);
        keys.sort(null);
        List<String> parts = new ArrayList<>();
        for (String k : keys) {
            JsonNode child = v.get(k);
            String s = render(child, depth + 1);
            if (child.isObject() && !isFile(child)) {
                s = "{" + s + "}";
            }
            parts.add(k + ": " + s);
        }
        return String.join("; ", parts);
    }

    private static boolean isFile(JsonNode n) {
        JsonNode c = n.get("content");
        return n.isObject() && c != null && c.isTextual() && c.asText().startsWith("attachment:");
    }

    // ---- sinks

    private interface RowSink extends AutoCloseable {
        void header(List<String> cells) throws IOException;

        void row(List<String> cells) throws IOException;

        @Override
        void close() throws IOException;
    }

    private static final class CsvSink implements RowSink {
        private final BufferedWriter out;

        CsvSink(Path file) throws IOException {
            out = new BufferedWriter(new OutputStreamWriter(Files.newOutputStream(file), StandardCharsets.UTF_8));
            out.write('﻿');
        }

        @Override public void header(List<String> cells) throws IOException { row(cells); }

        @Override
        public void row(List<String> cells) throws IOException {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < cells.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                String c = cells.get(i);
                if (c.indexOf(',') >= 0 || c.indexOf('"') >= 0 || c.indexOf('\n') >= 0 || c.indexOf('\r') >= 0) {
                    sb.append('"').append(c.replace("\"", "\"\"")).append('"');
                } else {
                    sb.append(c);
                }
            }
            out.write(sb.append("\r\n").toString());
        }

        @Override public void close() throws IOException { out.close(); }
    }

    private static final class XlsxSink implements RowSink {
        private final Path file;
        private final SXSSFWorkbook wb = new SXSSFWorkbook(100);
        { wb.setCompressTempFiles(true); }
        private final SXSSFSheet sheet = wb.createSheet("Responses");
        private int rowNo;

        XlsxSink(Path file) {
            this.file = file;
        }

        @Override
        public void header(List<String> cells) {
            CellStyle bold = wb.createCellStyle();
            Font font = wb.createFont();
            font.setBold(true);
            bold.setFont(font);
            write(cells, bold);
            sheet.createFreezePane(0, 1);
            for (int i = 0; i < cells.size(); i++) {
                sheet.setColumnWidth(i, (i == 0 ? 32 : i == 1 ? 22 : i == 2 ? 18 : 36) * 256);
            }
        }

        @Override public void row(List<String> cells) { write(cells, null); }

        private void write(List<String> cells, CellStyle style) {
            SXSSFRow row = sheet.createRow(rowNo++);
            for (int i = 0; i < cells.size(); i++) {
                SXSSFCell cell = row.createCell(i);
                cell.setCellValue(cells.get(i)); // always a string: Excel must not reinterpret ids or dates
                if (style != null) {
                    cell.setCellStyle(style);
                }
            }
        }

        @Override
        public void close() throws IOException {
            try (OutputStream os = Files.newOutputStream(file)) {
                wb.write(os);
            } finally {
                wb.dispose();
                wb.close();
            }
        }
    }

    private static void deleteQuietly(Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
                // best effort: the OS temp dir is cleaned eventually
            }
        }
    }
}
