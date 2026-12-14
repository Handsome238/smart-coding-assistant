package cn.edu.smartcoding.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import cn.edu.smartcoding.runner.api.RunnerController;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "runner.service-token=e-contract-test-only",
        // Allow Tomcat to drain the rejected upload without resetting the HTTP connection.
        "server.tomcat.max-swallow-size=5MB"
})
class RunnerContractBoundaryTest {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build();
    private static final int FOUR_MIB = 4 * 1024 * 1024;

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @MockitoSpyBean RunnerController controller;

    @AfterAll
    static void closeClient() {
        CLIENT.close();
    }

    // REG-SEC-07 — authenticated requests reach all four routes without granting execution.
    @Test
    void authenticatedRoutesReturnUncachedErrorsAndEchoValidRequestIds() throws Exception {
        String id = "E-" + "7".repeat(62);
        assertThat(error("POST", "", id, "{}", 422, "CAPABILITY_UNAVAILABLE")).isEqualTo(id);
        assertThat(error("GET", "/job-1", id, null, 422, "CAPABILITY_UNAVAILABLE")).isEqualTo(id);
        assertThat(error("POST", "/job-1/cancel", id, "{}", 422, "CAPABILITY_UNAVAILABLE")).isEqualTo(id);
        assertThat(error("GET", "/job-1/trace-events", id, null, 422, "CAPABILITY_UNAVAILABLE")).isEqualTo(id);
    }

    // REG-SEC-07 — a rejected correlation ID must not reappear in the header or JSON.
    @Test
    void invalidRequestIdsAreReplaced() throws Exception {
        for (String invalid : List.of("has spaces", "x".repeat(65))) {
            assertThat(error("GET", "/job-1", invalid, null, 422, "CAPABILITY_UNAVAILABLE"))
                    .isNotEqualTo(invalid);
        }
    }

    // REG-SEC-07 — the Content-Length guard must run before job submission.
    @Test
    void oversizedJobIsRejectedBeforeControllerEntry() throws Exception {
        assertThat(error("POST", "", "over-limit", jobBody(FOUR_MIB + 128), 413, "PAYLOAD_TOO_LARGE"))
                .isEqualTo("over-limit");
        verify(controller, never()).submit(any());

        assertThat(error("POST", "", "at-limit", jobBody(FOUR_MIB), 422, "CAPABILITY_UNAVAILABLE"))
                .isEqualTo("at-limit");
        verify(controller).submit(any());
    }

    private static String jobBody(int bytes) {
        String empty = "{\"sourceCode\":\"\"}";
        return empty.replace("\"\"", "\"" + "a".repeat(bytes - empty.length()) + "\"");
    }

    private String error(String method, String suffix, String id, String body, int status, String code) throws Exception {
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/runner/jobs" + suffix))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer e-contract-test-only")
                .header("Content-Type", "application/json").header("X-Request-Id", id)
                .method(method, publisher).build();
        var response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", method, request.uri()).isEqualTo(status);
        assertThat(response.headers().allValues("Cache-Control")).containsExactly("no-store");
        String returnedId = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(returnedId).matches("[A-Za-z0-9-]{1,64}");
        var envelope = json.readTree(response.body());
        assertThat(envelope.path("requestId").textValue()).isEqualTo(returnedId);
        assertThat(envelope.path("code").textValue()).isEqualTo(code);
        assertThat(envelope.path("message").textValue()).isNotBlank();
        assertThat(envelope.path("data").isNull()).isTrue();
        assertThat(envelope.at("/error/retryable")).isEqualTo(json.getNodeFactory().booleanNode(false));
        assertThat(envelope.at("/error/details")).isEqualTo(json.createArrayNode());
        return returnedId;
    }
}
