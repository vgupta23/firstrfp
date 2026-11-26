package com.rfiportal.response;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

/**
 * Server-side check that every unconditionally required question has an answer.
 *
 * <p>Limitation (deliberate): a question with a visibleIf, enableIf or requiredIf condition (or inside a panel that
 * has one, or with visible=false) depends on other answers and on SurveyJS expression evaluation, which the server
 * does not implement. Those are validated client-side only (the survey's own model.validate()); the server never
 * blocks a submit because of them. Required questions inside a dynamic panel's templateElements are checked once per
 * existing row.
 */
final class RequiredAnswers {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_LISTED = 10;
    private static final int MAX_DEPTH = 30;
    private static final List<String> CONDITIONS = List.of("visibleIf", "enableIf", "requiredIf");
    private static final List<String> NO_ANSWER_TYPES = List.of("html", "image", "expression");

    private RequiredAnswers() {}

    /** Titles (or names) of required questions without an answer, in survey order; empty when the survey is unreadable. */
    static List<String> missing(String surveyJson, JsonNode answers) {
        JsonNode survey;
        try {
            survey = MAPPER.readTree(surveyJson);
        } catch (Exception e) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        walk(survey, answers, out, 0);
        return out;
    }

    static String message(List<String> missing) {
        String listed = String.join(", ", missing.size() > MAX_LISTED ? missing.subList(0, MAX_LISTED) : missing);
        if (missing.size() > MAX_LISTED) {
            listed += " and " + (missing.size() - MAX_LISTED) + " more";
        }
        return "Please answer the required questions: " + listed;
    }

    /** container: the survey root, a page or a panel (anything that may hold "pages", "elements" or "templateElements"). */
    private static void walk(JsonNode container, JsonNode answers, List<String> out, int depth) {
        if (depth > MAX_DEPTH || container == null || !container.isObject()) {
            return;
        }
        for (String key : List.of("pages", "elements")) {
            JsonNode list = container.get(key);
            if (list != null && list.isArray()) {
                for (JsonNode child : list) {
                    visit(child, answers, out, depth + 1, key.equals("pages"));
                }
            }
        }
    }

    private static void visit(JsonNode node, JsonNode answers, List<String> out, int depth, boolean isPage) {
        if (!node.isObject() || depth > MAX_DEPTH) {
            return;
        }
        if (isConditional(node) || (node.has("visible") && !node.get("visible").asBoolean(true))) {
            return;
        }
        if (isPage || node.has("elements")) { // a page, or a panel: only a container, never answered itself
            walk(node, answers, out, depth);
            return;
        }
        String name = text(node, "name");
        String type = text(node, "type");
        if (name == null || (type != null && NO_ANSWER_TYPES.contains(type))) {
            return;
        }
        JsonNode value = answers.get(name);
        JsonNode template = node.get("templateElements");
        if (template != null && template.isArray()) { // dynamic panel: the answer is an array of row objects
            if (node.path("isRequired").asBoolean(false) && isEmpty(value)) {
                out.add(label(node, name));
            }
            if (value != null && value.isArray()) {
                for (JsonNode row : value) {
                    for (JsonNode t : template) {
                        visit(t, row, out, depth + 1, false);
                    }
                }
            }
            return;
        }
        if (node.path("isRequired").asBoolean(false) && isEmpty(value)) {
            out.add(label(node, name));
        }
    }

    private static boolean isConditional(JsonNode node) {
        for (String c : CONDITIONS) {
            JsonNode v = node.get(c);
            if (v != null && !v.isNull() && !(v.isTextual() && v.asText().isBlank())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isEmpty(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) {
            return true;
        }
        if (v.isTextual()) {
            return v.asText().isBlank();
        }
        return (v.isArray() || v.isObject()) && v.isEmpty();
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v != null && v.isTextual() && !v.asText().isBlank() ? v.asText() : null;
    }

    private static String label(JsonNode node, String name) {
        JsonNode title = node.get("title");
        String t = title != null && title.isTextual() && !title.asText().isBlank() ? title.asText()
                : title != null && title.isObject() ? text(title, "default") : null;
        String shown = t != null ? t : name;
        return shown.length() > 80 ? shown.substring(0, 80) + "..." : shown;
    }
}
