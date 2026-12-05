package cn.edu.smartcoding.backend.common;

import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.session.SessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InfrastructureFailureTest {
    @Test
    void controllerFailuresDistinguishUnavailableStorageFromProgrammingAndIntegrityErrors() throws Exception {
        var controller = new FailingController();
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        for (RuntimeException error : unavailable()) {
            controller.failure = error;
            mvc.perform(get("/failure").requestAttr(RequestContext.REQUEST_ID, "req-unavailable"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                    .andExpect(jsonPath("$.error.retryable").value(true))
                    .andExpect(jsonPath("$.requestId").value("req-unavailable"));
        }
        for (RuntimeException error : internal()) {
            controller.failure = error;
            mvc.perform(get("/failure").requestAttr(RequestContext.REQUEST_ID, "req-internal"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                    .andExpect(jsonPath("$.error.retryable").value(false));
        }
    }

    @Test
    void authenticationStorageFailuresUseTheSameClassificationBeforeMvc() throws Exception {
        var sessions = mock(SessionService.class);
        var properties = new AppProperties(new AppProperties.Security(Duration.ofDays(30), Duration.ofDays(1), 120), null, null);
        var mapper = new ObjectMapper();
        var filter = new ApiRequestFilter(sessions, properties, mapper, new RequestRateLimiter(properties, Clock.systemUTC()));
        for (RuntimeException error : unavailable()) {
            doThrow(error).when(sessions).authenticate(anyString());
            var response = filterResponse(filter);
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(mapper.readTree(response.getContentAsByteArray()).path("error").path("retryable").asBoolean()).isTrue();
        }
        for (RuntimeException error : internal()) {
            doThrow(error).when(sessions).authenticate(anyString());
            var response = filterResponse(filter);
            assertThat(response.getStatus()).isEqualTo(500);
            assertThat(mapper.readTree(response.getContentAsByteArray()).path("error").path("retryable").asBoolean()).isFalse();
        }
    }

    private MockHttpServletResponse filterResponse(ApiRequestFilter filter) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/capabilities");
        request.addHeader("Authorization", "Bearer " + "a".repeat(43));
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> { throw new AssertionError("Failed authentication must stop the chain"); });
        return response;
    }

    private List<RuntimeException> unavailable() {
        return List.of(new DataAccessResourceFailureException("offline"), new TransientDataAccessResourceException("retry"),
                new RecoverableDataAccessException("reconnect"), new CannotCreateTransactionException("connection unavailable"));
    }

    private List<RuntimeException> internal() {
        return List.of(new DataIntegrityViolationException("invalid stored relation"),
                new BadSqlGrammarException("query", "INVALID SQL", new SQLException("syntax error")));
    }

    @RestController
    static class FailingController {
        RuntimeException failure;
        @GetMapping("/failure")
        public Object failure() { throw failure; }
    }
}
