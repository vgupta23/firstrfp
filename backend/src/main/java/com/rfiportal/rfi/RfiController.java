package com.rfiportal.rfi;

import com.rfiportal.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.rfiportal.bank.QuestionBankController.QuestionResponse;
import jakarta.validation.constraints.NotEmpty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/rfis")
public class RfiController {

    public record CreateRfiRequest(
            @NotBlank @Size(max = 512) String title,
            @Size(max = 10000) String description,
            Instant closeAt) {}

    public record SurveyRequest(@NotBlank String surveyJson) {}

    public record AddQuestionsRequest(@NotEmpty @Size(max = 200) List<@jakarta.validation.constraints.NotNull UUID> bankItemIds) {}

    public record PromoteRequest(
            @NotBlank String questionName, @Size(max = 128) String category, List<@Size(max = 64) String> tags) {}

    private final RfiService service;

    public RfiController(RfiService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('SME_ROLE')")
    public RfiResponse create(CurrentUser me, @Valid @RequestBody CreateRfiRequest req) {
        return RfiResponse.from(service.create(me, req.title(), req.description(), req.closeAt()));
    }

    @PutMapping("/{id}/survey")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE')")
    public RfiResponse updateSurvey(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody SurveyRequest req) {
        return RfiResponse.from(service.updateSurvey(me, id, req.surveyJson()));
    }

    @PostMapping("/{id}/questions")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE')")
    public RfiResponse addQuestions(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody AddQuestionsRequest req) {
        return RfiResponse.from(service.addBankQuestions(me, id, req.bankItemIds()));
    }

    @PostMapping("/{id}/promote-question")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public QuestionResponse promote(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody PromoteRequest req) {
        return QuestionResponse.from(service.promoteQuestion(me, id, req.questionName(), req.category(), req.tags()));
    }
}
