package com.rfiportal.rfi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rfiportal.audit.AuditService;
import com.rfiportal.bank.QuestionBankItem;
import com.rfiportal.bank.QuestionBankService;
import com.rfiportal.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.Set;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RfiService {

    private final RfiRepository rfis;
    private final RfiNumberGenerator numbers;
    private final AuditService audit;
    private final Clock clock;
    private final QuestionBankService bank;
    private final ObjectMapper mapper;

    public RfiService(RfiRepository rfis, RfiNumberGenerator numbers, AuditService audit, Clock clock,
            QuestionBankService bank, ObjectMapper mapper) {
        this.bank = bank;
        this.mapper = mapper;
        this.rfis = rfis;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Rfi create(CurrentUser me, String title, String description, Instant closeAt) {
        Instant now = clock.instant();
        String number = numbers.next(now.atZone(ZoneOffset.UTC).getYear());
        Rfi rfi = rfis.save(new Rfi(number, title, description, me.userId(), now, closeAt));
        Map<String, Object> detail = new HashMap<>();
        detail.put("rfiNumber", number);
        detail.put("title", title);
        audit.record("RFI", rfi.getId(), "RFI_CREATED", me.userId(), detail);
        return rfi;
    }

    private static final int MAX_SURVEY_BYTES = 1024 * 1024;

    @Transactional
    public Rfi updateSurvey(CurrentUser me, UUID rfiId, String surveyJson) {
        Rfi rfi = lockEditable(me, rfiId);
        if (surveyJson == null || surveyJson.getBytes(StandardCharsets.UTF_8).length > MAX_SURVEY_BYTES) {
            throw bad("surveyJson is missing or exceeds 1 MB");
        }
        JsonNode survey = parseObject(surveyJson, "surveyJson");
        assertUniqueNames(survey);
        rfi.replaceSurvey(survey.toString());
        audit.record("RFI", rfiId, "RFI_SURVEY_UPDATED", me.userId(), Map.of());
        reopenIfApproved(me, rfi);
        return rfi;
    }

    @Transactional
    public Rfi addBankQuestions(CurrentUser me, UUID rfiId, List<UUID> bankItemIds) {
        Rfi rfi = lockEditable(me, rfiId);
        if (bankItemIds == null || bankItemIds.isEmpty()) {
            throw bad("bankItemIds must not be empty");
        }
        ObjectNode survey = (ObjectNode) parseObject(rfi.getSurveyJson(), "stored survey");
        JsonNode pagesNode = survey.get("pages");
        JsonNode rootElements = survey.get("elements");
        boolean hasPages = pagesNode != null && pagesNode.isArray() && !pagesNode.isEmpty();
        ArrayNode elements;
        if (!hasPages && rootElements != null && rootElements.isArray()) {
            elements = (ArrayNode) rootElements;
        } else {
            ArrayNode pages = pagesNode != null && pagesNode.isArray() ? (ArrayNode) pagesNode : survey.putArray("pages");
            ObjectNode last;
            if (pages.isEmpty() || !pages.get(pages.size() - 1).isObject()) {
                last = pages.addObject();
                last.put("name", "page1");
            } else {
                last = (ObjectNode) pages.get(pages.size() - 1);
            }
            JsonNode elementsNode = last.get("elements");
            elements = elementsNode != null && elementsNode.isArray() ? (ArrayNode) elementsNode : last.putArray("elements");
        }
        List<String> added = new java.util.ArrayList<>();
        for (UUID itemId : bankItemIds) {
            QuestionBankItem item = bank.findActive(itemId);
            JsonNode copy = parseObject(item.getQuestionJson(), "bank question");
            elements.add(copy);
            added.add(copy.path("name").asText());
        }
        assertUniqueNames(survey);
        String out = survey.toString();
        if (out.getBytes(StandardCharsets.UTF_8).length > MAX_SURVEY_BYTES) {
            throw bad("survey would exceed 1 MB");
        }
        rfi.replaceSurvey(out);
        Map<String, Object> detail = new HashMap<>();
        detail.put("bankItemIds", bankItemIds.stream().map(UUID::toString).toList());
        detail.put("questionNames", added);
        audit.record("RFI", rfiId, "RFI_QUESTIONS_ADDED", me.userId(), detail);
        reopenIfApproved(me, rfi);
        return rfi;
    }

    @Transactional
    public QuestionBankItem promoteQuestion(CurrentUser me, UUID rfiId, String questionName, String category, List<String> tags) {
        Rfi rfi = rfis.findById(rfiId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found"));
        requireLegalOrOwner(me, rfi);
        JsonNode question = findQuestion(parseObject(rfi.getSurveyJson(), "stored survey"), questionName);
        if (question == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found in RFI");
        }
        QuestionBankItem item = bank.create(me, category, tags, question.toString());
        Map<String, Object> detail = new HashMap<>();
        detail.put("questionName", questionName);
        detail.put("bankItemId", item.getId().toString());
        audit.record("RFI", rfiId, "RFI_QUESTION_PROMOTED", me.userId(), detail);
        return item;
    }

    /** Loads the RFI under a row lock and enforces who may edit it in its current state. */
    private Rfi lockEditable(CurrentUser me, UUID rfiId) {
        Rfi rfi = rfis.findForUpdate(rfiId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "RFI not found"));
        requireLegalOrOwner(me, rfi);
        boolean legal = me.has("legal_role");
        RfiStatus st = rfi.getStatus();
        boolean allowed = switch (st) {
            case DRAFT, APPROVED -> true;
            case LEGAL_REVIEW -> legal;
            case PUBLISHED, CLOSED -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "RFI cannot be edited in status " + st);
        }
        return rfi;
    }

    private static void requireLegalOrOwner(CurrentUser me, Rfi rfi) {
        boolean legal = me.has("legal_role");
        boolean owner = me.has("sme_role") && rfi.getCreatedBy().equals(me.userId());
        if (!legal && !owner) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed to access this RFI");
        }
    }

    private void reopenIfApproved(CurrentUser me, Rfi rfi) {
        if (rfi.getStatus() == RfiStatus.APPROVED) {
            RfiStatus from = RfiWorkflowService.apply(rfi, RfiWorkflowService.Action.REOPEN_ON_EDIT);
            audit.record("RFI", rfi.getId(), "RFI_REOPENED_TO_LEGAL_REVIEW", me.userId(),
                    Map.of("from", from.name(), "to", rfi.getStatus().name()));
        }
    }

    private JsonNode parseObject(String json, String what) {
        try {
            JsonNode n = mapper.readTree(json);
            if (n == null || !n.isObject()) {
                throw bad(what + " must be a JSON object");
            }
            return n;
        } catch (JsonProcessingException | RuntimeException e) {
            if (e instanceof ResponseStatusException r) {
                throw r;
            }
            throw bad(what + " is not valid JSON");
        }
    }

    private static void assertUniqueNames(JsonNode survey) {
        Set<String> seen = new HashSet<>();
        collectNames(survey.get("pages"), seen);
        collectNames(survey.get("elements"), seen);
    }

    private static void collectNames(JsonNode elements, Set<String> seen) {
        if (elements == null || !elements.isArray()) {
            return;
        }
        for (JsonNode e : elements) {
            JsonNode name = e.get("name");
            if (e.has("type") && name != null && name.isTextual() && !seen.add(name.asText())) {
                throw bad("Duplicate question name: " + name.asText());
            }
            collectNames(e.get("elements"), seen);
            collectNames(e.get("templateElements"), seen);
        }
    }

    private static JsonNode findQuestion(JsonNode survey, String name) {
        JsonNode found = findIn(survey.get("pages"), name);
        return found != null ? found : findIn(survey.get("elements"), name);
    }

    private static JsonNode findIn(JsonNode elements, String name) {
        if (elements == null || !elements.isArray()) {
            return null;
        }
        for (JsonNode e : elements) {
            if (e.has("type") && e.path("name").isTextual() && e.get("name").asText().equals(name)) {
                return e;
            }
            JsonNode inner = findIn(e.get("elements"), name);
            if (inner == null) {
                inner = findIn(e.get("templateElements"), name);
            }
            if (inner != null) {
                return inner;
            }
        }
        return null;
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
