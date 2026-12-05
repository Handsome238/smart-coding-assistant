package cn.edu.smartcoding.runner;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "runner.service-token=runner-test-token-only")
@AutoConfigureMockMvc
class RunnerBoundaryTest {
    @Autowired MockMvc mvc;

    @Test
    void healthIsAvailableWithoutGrantingExecution() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(post("/internal/runner/jobs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceCode\":\"System.exit(0);\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("RUNNER_UNAUTHORIZED"));
    }

    @Test
    void validServiceIdentityStillCannotRunStudentCode() throws Exception {
        mvc.perform(post("/internal/runner/jobs")
                        .header("Authorization", "Bearer runner-test-token-only")
                        .header("X-Request-Id", "runner-request-101")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceCode\":\"throw new Error();\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CAPABILITY_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.error.retryable").value(false))
                .andExpect(jsonPath("$.requestId").value("runner-request-101"))
                .andExpect(header().string("X-Request-Id", "runner-request-101"));
    }

    @Test
    void statusCancelAndTraceNeverInventJobsOrEvents() throws Exception {
        mvc.perform(get("/internal/runner/jobs/never-created")
                        .header("Authorization", "Bearer runner-test-token-only"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CAPABILITY_UNAVAILABLE"));
        mvc.perform(post("/internal/runner/jobs/never-created/cancel")
                        .header("Authorization", "Bearer runner-test-token-only"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/internal/runner/jobs/never-created/trace-events")
                        .header("Authorization", "Bearer runner-test-token-only"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void wrongTokenIsNotAccepted() throws Exception {
        mvc.perform(get("/internal/runner/jobs/job-1")
                        .header("Authorization", "Bearer invalid-test-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("RUNNER_UNAUTHORIZED"));
    }

    @Test
    void advertisedOversizedBodyIsRejectedBeforeAcceptance() throws Exception {
        mvc.perform(post("/internal/runner/jobs")
                        .header("Authorization", "Bearer runner-test-token-only")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[4 * 1024 * 1024 + 1]))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
    }
}
