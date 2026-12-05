package cn.edu.smartcoding.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercise real container path parsing, including an application context path. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.servlet.context-path=/boundary",
        "spring.datasource.url=jdbc:h2:mem:api-boundary-tests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver"
})
class ApiBoundaryTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();

    @AfterEach
    void closeClient() { http.close(); }

    @Test
    void canonicalPublicAndAuthenticatedPathsWorkWithAContextPath() throws Exception {
        var health = send("GET", "/actuator/health", null, null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(health.body()).path("status").asText()).isEqualTo("UP");
        String token = createSession();
        var current = send("GET", "/api/sessions/current", null, token);
        assertThat(current.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(current.body()).path("data").path("learnerId").asText()).startsWith("l-");
        assertThat(send("GET", "/api/capabilities", null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/unlisted-route", null, null).statusCode()).isEqualTo(401);
        assertError(send("GET", "/api/capabilities?extra=1", null, token), 400, "VALIDATION_ERROR");
        assertError(send("POST", "/api/sessions?extra=1", "{\"displayName\":\"Boundary\"}", null),
                400, "VALIDATION_ERROR");
    }

    @Test
    void encodedAndMatrixAliasesCannotReachPublicCreationOrProtectedRoutes() throws Exception {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM learner_session", Integer.class);
        for (String path : List.of("/api;v=1/sessions", "/%61pi/sessions", "/api/%73essions", "/api//sessions")) {
            assertError(send("POST", path, "{\"displayName\":\"Path alias\"}", null), 400, "VALIDATION_ERROR");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM learner_session", Integer.class)).isEqualTo(before);
        for (String path : List.of("/api;v=1/capabilities", "/%61pi/capabilities")) {
            assertError(send("GET", path, null, null), 400, "VALIDATION_ERROR");
        }
    }

    @Test
    void realHttpRequestsStillEnforceTheBodyLimitAndForbiddenGetBodies() throws Exception {
        String oversized = "x".repeat(262145);
        assertError(send("POST", "/api/sessions", oversized, null), 413, "PAYLOAD_TOO_LARGE");
        String token = createSession();
        assertError(send("POST", "/api/exercises", oversized, token), 413, "PAYLOAD_TOO_LARGE");
        assertError(send("GET", "/api/sessions/current", "{}", token), 400, "VALIDATION_ERROR");
    }

    private String createSession() throws Exception {
        var created = send("POST", "/api/sessions", "{\"displayName\":\"Boundary\"}", null);
        assertThat(created.statusCode()).isEqualTo(201);
        return mapper.readTree(created.body()).path("data").path("accessToken").asText();
    }

    private HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/boundary" + path))
                .timeout(Duration.ofSeconds(10)).header("X-Client-Id", UUID.randomUUID().toString())
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertError(HttpResponse<String> response, int status, String code) throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.path("code").asText()).isEqualTo(code);
        assertThat(body.path("requestId").asText()).isNotBlank();
        assertThat(response.headers().firstValue("X-Request-Id")).contains(body.path("requestId").asText());
    }
}
