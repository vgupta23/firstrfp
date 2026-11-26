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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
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

    public record DeadlineRequest(@jakarta.validation.constraints.NotNull Instant closeAt) {}

    public record SurveyRequest(@NotBlank String surveyJson) {}

    public record AddQuestionsRequest(@NotEmpty @Size(max = 200) List<@jakarta.validation.constraints.NotNull UUID> bankItemIds) {}

    public record PromoteRequest(
            @NotBlank String questionName, @Size(max = 128) String category, List<@Size(max = 64) String> tags) {}

    public record ReturnRequest(@Size(max = 4000) String comment) {}

    public record AuditEntryResponse(Long seq, java.time.Instant at, UUID actorId, String action,
            java.util.Map<String, Object> detail) {
        static AuditEntryResponse from(com.rfiportal.audit.AuditLog a) {
            return new AuditEntryResponse(a.getSeq(), a.getAt(), a.getActorId(), a.getAction(), a.getDetail());
        }
    }

    public record VersionResponse(UUID id, int versionNo, java.time.Instant approvedAt, String surveyJson) {
        static VersionResponse from(RfiVersion v) {
            return new VersionResponse(v.getId(), v.getVersionNo(), v.getApprovedAt(), v.getSurveyJson());
        }
    }

    private final RfiService service;
    private final RfiWorkflowService workflow;

    public RfiController(RfiService service, RfiWorkflowService workflow) {
        this.service = service;
        this.workflow = workflow;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public List<RfiResponse> list(@RequestParam(defaultValue = "active") String scope) {
        return workflow.list(scope).stream().map(RfiResponse::from).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public RfiResponse get(@PathVariable UUID id) {
        return RfiResponse.from(workflow.get(id));
    }

    @GetMapping("/{id}/history")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public List<AuditEntryResponse> history(CurrentUser me, @PathVariable UUID id) {
        return workflow.history(me, id).stream().map(AuditEntryResponse::from).toList();
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE','ADMIN_ROLE')")
    public List<VersionResponse> versions(@PathVariable UUID id) {
        return workflow.versions(id).stream().map(VersionResponse::from).toList();
    }

    @PostMapping("/{id}/submit")
    @PreAuthorize("hasRole('SME_ROLE')")
    public RfiResponse submit(CurrentUser me, @PathVariable UUID id) {
        return RfiResponse.from(workflow.submit(me, id));
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasRole('LEGAL_ROLE')")
    public RfiResponse approve(CurrentUser me, @PathVariable UUID id) {
        return RfiResponse.from(workflow.approve(me, id));
    }

    @PostMapping("/{id}/return")
    @PreAuthorize("hasRole('LEGAL_ROLE')")
    public RfiResponse returnToDraft(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody ReturnRequest req) {
        return RfiResponse.from(workflow.returnToDraft(me, id, req.comment()));
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('SME_ROLE')")
    public RfiResponse publish(CurrentUser me, @PathVariable UUID id) {
        return RfiResponse.from(workflow.publish(me, id));
    }

    @PutMapping("/{id}/deadline")
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE')")
    public RfiResponse setDeadline(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody DeadlineRequest req) {
        return RfiResponse.from(workflow.setDeadline(me, id, req.closeAt()));
    }

    @PostMapping("/{id}/extend")
    @PreAuthorize("hasRole('SME_ROLE')")
    public RfiResponse extend(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody DeadlineRequest req) {
        return RfiResponse.from(workflow.extend(me, id, req.closeAt()));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasRole('SME_ROLE')")
    public RfiResponse close(CurrentUser me, @PathVariable UUID id) {
        return RfiResponse.from(workflow.close(me, id));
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
    @PreAuthorize("hasAnyRole('SME_ROLE','LEGAL_ROLE')")
    public QuestionResponse promote(CurrentUser me, @PathVariable UUID id, @Valid @RequestBody PromoteRequest req) {
        return QuestionResponse.from(service.promoteQuestion(me, id, req.questionName(), req.category(), req.tags()));
    }
}
