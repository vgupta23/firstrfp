package com.rfiportal.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.rfi.WorkflowTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Import(ErrorBodyTest.Thrower.class)
class ErrorBodyTest extends WorkflowTestSupport {

    @RestController
    static class Thrower {
        @GetMapping("/api/test-only/boom")
        String boom() {
            throw new IllegalStateException("secret internal detail");
        }
    }

    @Test
    void conflict_returnsCuratedMessage() throws Exception {
        UUID rfi = newRfiWithSurvey();
        act(rfi, "approve", legal()).andExpect(status().isConflict());
        JsonNode body = json.readTree(act(rfi, "approve", legal()).andExpect(status().isConflict()).andReturn()
                .getResponse().getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(409);
        assertThat(body.get("error").asText()).isEqualTo("Conflict");
        assertThat(body.get("message").asText()).isEqualTo("Cannot APPROVE an RFI in status DRAFT");
        assertThat(body.get("path").asText()).isEqualTo("/api/rfis/" + rfi + "/approve");
        assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("status", "error", "message", "path");
    }

    @Test
    void badRequest_returnsCuratedMessage() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = newVendor("sub-err-" + UUID.randomUUID(), "QUALIFIED");
        JsonNode body = json.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/vendor/rfis/" + rfi + "/response").with(v.caller())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"answersJson\":\"not json\"}"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        assertThat(body.get("message").asText()).isEqualTo("answersJson is not valid JSON");
    }

    @Test
    void unexpectedException_isNotConvertedAndLeaksNoMessage() {
        assertThatThrownBy(() -> mvc.perform(get("/api/test-only/boom").with(sme())))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void other_defaultBodiesStayMessageFree() throws Exception {
        String body = mvc.perform(get("/api/vendor/profile")).andExpect(status().isUnauthorized()).andReturn()
                .getResponse().getContentAsString();
        assertThat(body).doesNotContain("\"message\"");
        mvc.perform(post("/api/vendor/profile").with(sme())).andExpect(status().is4xxClientError());
    }
}
