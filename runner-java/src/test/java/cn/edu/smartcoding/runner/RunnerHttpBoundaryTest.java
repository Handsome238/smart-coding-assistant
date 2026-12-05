package cn.edu.smartcoding.runner;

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

import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP verifies the container's decoding and MVC routing, including a context path. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "runner.service-token=runner-http-test-only", "server.servlet.context-path=/worker"
})
class RunnerHttpBoundaryTest {
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;

    @AfterAll
    static void closeClient() { CLIENT.close(); }

    @Test
    void encodedAndMatrixParameterAliasesRequireIdentityBeforeReachingTheActualController() throws Exception {
        for (String path : List.of("/internal/%72unner/jobs", "/%69nternal/runner/jobs",
                "/internal/runner;v=1/jobs", "/internal/runner/%6aobs")) {
            HttpResponse<String> missing = send("POST", path, null);
            assertThat(missing.statusCode()).as(path).isEqualTo(401);
            assertCode(missing, "RUNNER_UNAUTHORIZED");
            HttpResponse<String> wrong = send("POST", path, "wrong-test-token");
            assertThat(wrong.statusCode()).as(path).isEqualTo(401);
            assertCode(wrong, "RUNNER_UNAUTHORIZED");
            HttpResponse<String> authorized = send("POST", path, "runner-http-test-only");
            assertThat(authorized.statusCode()).as(path + " actually resolves to the job controller").isEqualTo(422);
            assertCode(authorized, "CAPABILITY_UNAVAILABLE");
        }
    }

    @Test
    void onlyTheExactHealthPathIsPublicWithinTheConfiguredContext() throws Exception {
        HttpResponse<String> health = send("GET", "/actuator/health", null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(health.body()).path("status").asText()).isEqualTo("UP");
        for (String path : List.of("/%61ctuator/health", "/actuator;v=1/health", "/actuator/health/")) {
            HttpResponse<String> response = send("GET", path, null);
            assertThat(response.statusCode()).as(path).isEqualTo(401);
            assertCode(response, "RUNNER_UNAUTHORIZED");
        }
    }

    @Test
    void unknownPathsAlsoRequireIdentityAndCanonicalJobRoutesStillWork() throws Exception {
        HttpResponse<String> unknown = send("GET", "/not-an-endpoint", null);
        assertThat(unknown.statusCode()).isEqualTo(401);
        assertCode(unknown, "RUNNER_UNAUTHORIZED");
        HttpResponse<String> job = send("GET", "/internal/runner/jobs/job-1", "runner-http-test-only");
        assertThat(job.statusCode()).isEqualTo(422);
        assertCode(job, "CAPABILITY_UNAVAILABLE");
    }

    private HttpResponse<String> send(String method, String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/worker" + path))
                .timeout(Duration.ofSeconds(5)).method(method, HttpRequest.BodyPublishers.noBody());
        if (token != null) request.header("Authorization", "Bearer " + token);
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertCode(HttpResponse<String> response, String code) throws Exception {
        assertThat(mapper.readTree(response.body()).path("code").asText()).isEqualTo(code);
    }
}
