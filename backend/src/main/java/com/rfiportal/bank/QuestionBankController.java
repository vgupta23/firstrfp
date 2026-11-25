package com.rfiportal.bank;

import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/bank")
public class QuestionBankController {

    public record QuestionRequest(
            @Size(max = 128) String category,
            List<@Size(max = 64) String> tags,
            @NotBlank String questionJson) {}

    public record QuestionResponse(
            UUID id, String category, List<String> tags, String questionJson, boolean active, UUID createdBy) {

        public static QuestionResponse from(QuestionBankItem i) {
            return new QuestionResponse(
                    i.getId(), i.getCategory(), List.copyOf(i.getTags()), i.getQuestionJson(), i.isActive(), i.getCreatedBy());
        }
    }

    private final QuestionBankService service;

    public QuestionBankController(QuestionBankService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public List<QuestionResponse> list(
            @RequestParam(required = false) String category, @RequestParam(required = false) String q) {
        return service.list(category, q).stream().map(QuestionResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public QuestionResponse create(CurrentUser me, @Valid @RequestBody QuestionRequest req) {
        return QuestionResponse.from(service.create(me, req.category(), req.tags(), req.questionJson()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('LEGAL_ROLE','ADMIN_ROLE')")
    public QuestionResponse update(@PathVariable UUID id, @Valid @RequestBody QuestionRequest req) {
        return QuestionResponse.from(service.update(id, req.category(), req.tags(), req.questionJson()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('LEGAL_ROLE','ADMIN_ROLE')")
    public void delete(@PathVariable UUID id) {
        service.delete(id);
    }
}
