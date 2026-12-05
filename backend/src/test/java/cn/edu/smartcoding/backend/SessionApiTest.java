package cn.edu.smartcoding.backend;

import cn.edu.smartcoding.backend.session.CreateSessionRequest;
import cn.edu.smartcoding.backend.session.SessionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:backend-tests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
class SessionApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired SessionService sessions;

    @BeforeEach
    void clearData() {
        jdbc.update("DELETE FROM session_creation_requests");
        jdbc.update("DELETE FROM learner_session");
    }

    @Test
    void createReadCapabilitiesAndRevoke() throws Exception {
        JsonNode session = create("学习者甲");
        String token = session.path("accessToken").asText();
        assertThat(token).hasSize(43);
        mvc.perform(get("/api/sessions/current").header("Authorization", "Bearer " + token)
                        .header("X-Request-Id", "check-current-123"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "check-current-123"))
                .andExpect(jsonPath("$.requestId").value("check-current-123"))
                .andExpect(jsonPath("$.data.displayName").value("学习者甲"))
                .andExpect(jsonPath("$.data.learnerId").value(session.path("learnerId").asText()))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());
        mvc.perform(get("/api/capabilities").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.languages[0].id").value("java"))
                .andExpect(jsonPath("$.data.languages[0].run").value(false))
                .andExpect(jsonPath("$.data.languages[1].enabled").value(false))
                .andExpect(jsonPath("$.data.features.customExercises").value(false))
                .andExpect(jsonPath("$.data.limits.maxToolCalls").value(1))
                .andExpect(jsonPath("$.data.limits.requestBytes").value(262144));
        mvc.perform(delete("/api/sessions/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revoked").value(true));
        mvc.perform(get("/api/sessions/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
    }

    @Test
    void missingAndForgedCredentialsCannotRead() throws Exception {
        mvc.perform(get("/api/capabilities"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.error.retryable").value(false));
        mvc.perform(get("/api/sessions/current").header("Authorization", "Bearer " + "a".repeat(43)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void sessionCreationReplaysAndRejectsChangedRequest() throws Exception {
        String clientId = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        JsonNode first = body(mvc.perform(createRequest(clientId, key, "{\"displayName\":\"小明\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        JsonNode replay = body(mvc.perform(createRequest(clientId, key, "{  \"displayName\" : \"小明\"  }"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(replay).isEqualTo(first);
        mvc.perform(createRequest(clientId, key, "{\"displayName\":\"小红\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM learner_session", Integer.class)).isEqualTo(1);
    }

    @Test
    void persistedIdempotencyRecordDoesNotReviveRevokedToken() throws Exception {
        String clientId = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        JsonNode original = body(mvc.perform(createRequest(clientId, key, "{\"displayName\":\"小明\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String token = original.path("accessToken").asText();
        mvc.perform(delete("/api/sessions/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        JsonNode retry = body(mvc.perform(createRequest(clientId, key, "{\"displayName\":\"小明\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(retry).isEqualTo(original);
        mvc.perform(get("/api/sessions/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentIdenticalRequestsCreateOneSession() throws Exception {
        String clientId = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<Callable<String>>();
            for (int i = 0; i < 8; i++) {
                tasks.add(() -> sessions.create(clientId, key, new CreateSessionRequest("并发测试")).sessionId());
            }
            var ids = new ArrayList<String>();
            for (var result : pool.invokeAll(tasks)) {
                ids.add(result.get());
            }
            assertThat(ids.stream().distinct().count()).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM learner_session", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_creation_requests", Integer.class)).isEqualTo(1);
    }

    @Test
    void expiredSessionIsNotRenewedAndActiveSessionIsRenewed() throws Exception {
        JsonNode first = create("过期测试");
        String token = first.path("accessToken").asText();
        jdbc.update("UPDATE learner_session SET expires_at = ?", Timestamp.from(Instant.now().minusSeconds(1)));
        mvc.perform(get("/api/sessions/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
        JsonNode second = create("续期测试");
        jdbc.update("UPDATE learner_session SET expires_at = ? WHERE session_id = ?",
                Timestamp.from(Instant.now().plusSeconds(60)), second.path("sessionId").asText());
        JsonNode renewed = body(mvc.perform(get("/api/sessions/current")
                        .header("Authorization", "Bearer " + second.path("accessToken").asText()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(Instant.parse(renewed.path("expiresAt").asText())).isAfter(Instant.now().plusSeconds(29 * 86400));
    }

    @Test
    void validatesUnknownFieldsScalarTypesAndHeaders() throws Exception {
        for (String invalid : new String[]{"{}", "{\"displayName\":123}", "{\"displayName\":true}", "{\"displayName\":\"\"}",
                "{\"displayName\":\"同学\",\"displayName\":\"另一人\"}",
                "{\"displayName\":\"同学\"} {}",
                "{\"displayName\":\"同学\",\"learnerId\":\"victim\"}",
                "{\"displayName\":\"" + "字".repeat(25) + "\"}"}) {
            mvc.perform(createRequest(UUID.randomUUID().toString(), UUID.randomUUID().toString(), invalid))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(createRequest("short", "invalid!", "{\"displayName\":\"同学\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"同学\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsOversizedJsonBeforeParsingAndHidesUnknownRoutes() throws Exception {
        mvc.perform(createRequest(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "x".repeat(262145)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        String token = create("路由测试").path("accessToken").asText();
        mvc.perform(get("/api/sessions/current?learnerId=victim").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/does-not-exist").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    private JsonNode create(String displayName) throws Exception {
        return body(mvc.perform(createRequest(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                        mapper.writeValueAsString(new CreateSessionRequest(displayName))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode body(String response) throws Exception {
        return mapper.readTree(response).path("data");
    }

    private static MockHttpServletRequestBuilder createRequest(String clientId, String key, String json) {
        return post("/api/sessions").header("X-Client-Id", clientId).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(json);
    }
}
