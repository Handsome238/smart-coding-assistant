package cn.edu.smartcoding.runner;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "runner.service-token=")
@AutoConfigureMockMvc
class UnconfiguredRunnerTest {
    @Autowired MockMvc mvc;

    @Test
    void missingSecretDoesNotPreventHealthOrPermitExecution() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(post("/internal/runner/jobs"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RUNNER_UNAVAILABLE"));
        mvc.perform(post("/internal/runner;v=1/jobs"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RUNNER_UNAVAILABLE"));
        mvc.perform(get("/not-an-endpoint"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RUNNER_UNAVAILABLE"));
    }
}
