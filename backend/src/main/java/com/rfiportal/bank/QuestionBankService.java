package com.rfiportal.bank;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.security.CurrentUser;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class QuestionBankService {

    private final QuestionBankRepository repository;
    private final ObjectMapper mapper;
    private final Clock clock;

    public QuestionBankService(QuestionBankRepository repository, ObjectMapper mapper, Clock clock) {
        this.repository = repository;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<QuestionBankItem> list(String category, String q) {
        return repository.search(blankToEmpty(category), blankToEmpty(q));
    }

    @Transactional
    public QuestionBankItem create(CurrentUser me, String category, List<String> tags, String questionJson) {
        String title = validatedTitle(questionJson);
        return repository.save(new QuestionBankItem(category, clean(tags), title, questionJson, me.userId(), clock.instant()));
    }

    @Transactional
    public QuestionBankItem update(UUID id, String category, List<String> tags, String questionJson) {
        QuestionBankItem item = find(id);
        item.update(category, clean(tags), validatedTitle(questionJson), questionJson);
        return item;
    }

    @Transactional
    public void delete(UUID id) {
        find(id).deactivate();
    }

    @Transactional(readOnly = true)
    public QuestionBankItem findActive(UUID id) {
        return find(id);
    }

    private QuestionBankItem find(UUID id) {
        return repository.findById(id)
                .filter(QuestionBankItem::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found"));
    }

    /** Validates the SurveyJS question JSON and returns a display title (title text, else name). */
    private String validatedTitle(String questionJson) {
        JsonNode node;
        try {
            node = mapper.readTree(questionJson);
        } catch (JsonProcessingException | RuntimeException e) {
            throw bad("questionJson is not valid JSON");
        }
        if (node == null || !node.isObject() || !isText(node.get("name")) || !isText(node.get("type"))) {
            throw bad("questionJson must be a JSON object with non-empty name and type");
        }
        String name = node.get("name").asText();
        JsonNode title = node.get("title");
        String t = isText(title) ? title.asText() : name;
        return t.length() > 512 ? t.substring(0, 512) : t;
    }

    private static boolean isText(JsonNode n) {
        return n != null && n.isTextual() && !n.asText().isBlank();
    }

    private static List<String> clean(List<String> tags) {
        return tags == null ? List.of() : tags.stream().filter(t -> t != null && !t.isBlank()).map(String::trim).toList();
    }

    private static String blankToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
