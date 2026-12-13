package cn.edu.smartcoding.backend;

import cn.edu.smartcoding.backend.session.CreateSessionRequest;
import cn.edu.smartcoding.backend.session.SessionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:exercise-version-tests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
class ExerciseVersionsApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired SessionService sessions;

    @BeforeEach
    void clearData() {
        for (String table : List.of("exercise_restore_requests", "exercise_history", "exercise_confirmation_requests",
                "test_case", "personal_test_version", "exercise_version", "exercise_creation_requests",
                "exercise_draft", "exercise", "session_creation_requests", "learner_session")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    void testEditsCreateOnlyANewTestVersionAndLeaveDraftAndDefinitionUntouched() throws Exception {
        var owner = learner(); String id = confirmed(owner, "测试编辑");
        JsonNode beforeDraft = read(owner, id, "/draft");
        JsonNode original = read(owner, id, "/tests");
        String caseId = original.path("cases").get(0).path("caseId").asText();
        ObjectNode body = testsBody(1, 1, testCase().put("caseId", caseId).put("expected", 3), observation());
        JsonNode saved = updateTests(owner, id, body);
        assertThat(saved.path("exerciseVersion").asLong()).isEqualTo(1);
        assertThat(saved.path("testVersion").asLong()).isEqualTo(2);
        assertThat(saved.path("cases")).hasSize(2);
        assertThat(saved.path("cases").get(0).path("caseId").asText()).isEqualTo(caseId);
        assertThat(saved.path("cases").get(0).path("expected").asInt()).isEqualTo(3);
        assertThat(saved.path("cases").get(1).path("comparisonEligible").asBoolean()).isFalse();
        assertThat(read(owner, id, "/tests")).isEqualTo(saved);
        assertThat(testsAt(owner, id, 1, 1)).isEqualTo(original);
        assertThat(read(owner, id, "/draft")).isEqualTo(beforeDraft);
        JsonNode current = read(owner, id, "");
        assertThat(current.path("definition")).isEqualTo(beforeDraft.path("definition"));
        assertThat(current.path("currentExerciseVersion").asLong()).isEqualTo(1);
        assertThat(current.path("currentTestVersion").asLong()).isEqualTo(2);
        assertThat(current.path("practiceStatus").asText()).isEqualTo("NOT_STARTED");
        assertCounts(id, 1, 2, 2);
    }

    @Test
    void replacingTestsRemovesMissingCasesAndAllowsAnExplicitEmptySet() throws Exception {
        var owner = learner(); String id = confirmed(owner, "完整替换");
        String firstId = read(owner, id, "/tests").path("cases").get(0).path("caseId").asText();
        JsonNode replaced = updateTests(owner, id, testsBody(1, 1, testCase().put("expected", 4)));
        assertThat(replaced.path("cases")).hasSize(1);
        assertThat(replaced.path("cases").get(0).path("caseId").asText()).isNotEqualTo(firstId);
        JsonNode empty = updateTests(owner, id, testsBody(1, 2));
        assertThat(empty.path("testVersion").asLong()).isEqualTo(3);
        assertThat(empty.path("cases")).isEmpty();
        assertThat(testsAt(owner, id, 1, 1).path("cases").get(0).path("caseId").asText()).isEqualTo(firstId);
        ObjectNode removedId = testsBody(1, 3, testCase().put("caseId", firstId));
        mvc.perform(testsRequest(owner, id, removedId)).andExpect(status().isBadRequest());
        assertCounts(id, 1, 3, 3);
    }

    @Test
    void updateRequiresExplicitFieldsStrictTypesAndNoExtraParameters() throws Exception {
        var owner = learner(); String id = confirmed(owner, "请求校验");
        List<ObjectNode> invalid = new ArrayList<>();
        for (String field : List.of("exerciseVersion", "baseTestVersion", "cases")) {
            ObjectNode missing = testsBody(1, 1); missing.remove(field); invalid.add(missing);
            ObjectNode nil = testsBody(1, 1); nil.putNull(field); invalid.add(nil);
        }
        invalid.add(testsBody(0, 1)); invalid.add(testsBody(1, -1));
        invalid.add(testsBody(1, 1).put("baseTestVersion", 1.5));
        invalid.add(testsBody(1, 1).put("exerciseVersion", "1"));
        invalid.add(testsBody(1, 1).put("exerciseVersion", 9_007_199_254_740_992L));
        invalid.add(testsBody(1, 1).put("ownerLearnerId", owner.id()));
        for (ObjectNode body : invalid) {
            mvc.perform(testsRequest(owner, id, body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(testsRequest(owner, id, testsBody(1, 1)).param("extra", "1"))
                .andExpect(status().isBadRequest());
        assertCounts(id, 1, 1, 1);
    }

    @Test
    void invalidTestsAndSourcesNeverLeaveAPartialNewVersion() throws Exception {
        var owner = learner(); String id = confirmed(owner, "用例校验");
        ObjectNode wrongValue = testCase(); ((ObjectNode) wrongValue.path("input")).put("k", 999999);
        mvc.perform(testsRequest(owner, id, testsBody(1, 1, testCase(), wrongValue)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INPUT_INVALID"));
        for (ObjectNode invalid : List.of(testCase().put("expectedSource", "REVIEWED_REFERENCE"),
                testCase().put("userConfirmed", false), testCase().put("caseId", "uc-other-test"))) {
            mvc.perform(testsRequest(owner, id, testsBody(1, 1, invalid)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(testsRequest(owner, id, testsBody(1, 1, testCase().put("suggestionId", "suggestion-unavailable"))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        ObjectNode large = testsBody(1, 1);
        for (int i = 0; i < 31; i++) ((ArrayNode) large.path("cases")).add(testCase());
        mvc.perform(testsRequest(owner, id, large)).andExpect(status().isPayloadTooLarge());
        assertCounts(id, 1, 1, 1);
        assertThat(read(owner, id, "").path("currentTestVersion").asLong()).isEqualTo(1);
    }

    @Test
    void unchangedModelCasesKeepTheirSourceAndChangedValuesBecomeUserProvided() throws Exception {
        var owner = learner(); String id = confirmed(owner, "来源继承");
        JsonNode original = seedModelSource(id, 1);
        String caseId = original.path("caseId").asText();
        JsonNode retained = updateTests(owner, id, testsBody(1, 1, testCase().put("caseId", caseId)));
        assertThat(retained.path("cases").get(0).path("expectedSource").asText()).isEqualTo("MODEL_SUGGESTED");
        assertThat(retained.path("cases").get(0).path("suggestionId").asText()).isEqualTo("suggestion-original");
        assertThat(retained.path("cases").get(0).path("verificationStatus").asText()).isEqualTo("USER_CONFIRMED");
        JsonNode edited = updateTests(owner, id, testsBody(1, 2, testCase().put("caseId", caseId).put("expected", 3)));
        assertThat(edited.path("cases").get(0).path("expectedSource").asText()).isEqualTo("USER");
        assertThat(edited.path("cases").get(0).path("suggestionId").isNull()).isTrue();
        assertThat(testsAt(owner, id, 1, 1).path("cases").get(0)).isEqualTo(original);
    }

    @Test
    void readingTestsRequiresARealAssociatedPairAndRejectsAmbiguousQueries() throws Exception {
        var owner = learner(); String id = confirmed(owner, "版本查询");
        updateTests(owner, id, testsBody(1, 1));
        edit(owner, id, 2, "新版题意"); confirm(owner, id, key(), confirmBody(3, 1L, 2L));
        assertThat(testsAt(owner, id, 1, 2).path("cases")).isEmpty();
        for (long[] pair : List.of(new long[]{1, 3}, new long[]{2, 1}, new long[]{9, 9})) {
            mvc.perform(auth(get(path(id, "/tests")).param("exerciseVersion", Long.toString(pair[0]))
                            .param("testVersion", Long.toString(pair[1])), owner))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TEST_VERSION_MISMATCH"));
        }
        for (MockHttpServletRequestBuilder request : List.of(
                get(path(id, "/tests")).param("exerciseVersion", "1"),
                get(path(id, "/tests")).param("exerciseVersion", "1", "1").param("testVersion", "1"),
                get(path(id, "/tests")).param("exerciseVersion", "1.0").param("testVersion", "1"),
                get(path(id, "/tests")).param("extra", "1"))) {
            mvc.perform(auth(request, owner)).andExpect(status().isBadRequest());
        }
    }

    @Test
    void unconfirmedExercisesHaveEmptyHistoryAndCannotMaintainOrRestoreTests() throws Exception {
        var owner = learner(); String id = create(owner, "尚未确认");
        JsonNode history = read(owner, id, "/history");
        assertThat(history.path("items")).isEmpty();
        assertThat(history.path("hasMore").asBoolean()).isFalse();
        assertThat(history.path("nextCursor").isNull()).isTrue();
        for (MockHttpServletRequestBuilder request : List.of(auth(get(path(id, "/tests")), owner),
                testsRequest(owner, id, testsBody(1, 1)), restoreRequest(owner, id, key(), restoreBody(1, 1, 1, 1)))) {
            mvc.perform(request).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("EXERCISE_NOT_CONFIRMED"));
        }
        assertCounts(id, 0, 0, 0);
    }

    @Test
    void allNewRoutesRequireAuthenticationAndHideOtherLearnersResources() throws Exception {
        var owner = learner(); var other = learner(); String id = confirmed(owner, "私人版本");
        for (String suffix : List.of("/tests", "/history")) {
            mvc.perform(get(path(id, suffix))).andExpect(status().isUnauthorized());
            mvc.perform(auth(get(path(id, suffix)), other)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        mvc.perform(put(path(id, "/tests")).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(testsBody(1, 1)))).andExpect(status().isUnauthorized());
        mvc.perform(post(path(id, "/restore")).header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(restoreBody(1, 1, 1, 1)))).andExpect(status().isUnauthorized());
        for (String target : List.of(id, "ex-missing")) {
            mvc.perform(testsRequest(other, target, testsBody(1, 1))).andExpect(status().isNotFound());
            mvc.perform(restoreRequest(other, target, key(), restoreBody(1, 1, 1, 1))).andExpect(status().isNotFound());
        }
        assertCounts(id, 1, 1, 1);
    }

    @Test
    void historyRecordsPublishedChangesButNotDraftEditsOrIdempotentRetries() throws Exception {
        var owner = learner(); String id = create(owner, "历史事件");
        edit(owner, id, 1, "首次定义");
        assertThat(read(owner, id, "/history").path("items")).isEmpty();
        String confirmKey = key(); ObjectNode first = confirmBody(2, null, null);
        confirm(owner, id, confirmKey, first); confirm(owner, id, confirmKey, first);
        updateTests(owner, id, testsBody(1, 1));
        edit(owner, id, 2, "重新定义");
        assertThat(read(owner, id, "/history").path("items")).hasSize(2);
        confirm(owner, id, key(), confirmBody(3, 1L, 2L));
        restore(owner, id, key(), restoreBody(1, 1, 2, 3));
        JsonNode events = read(owner, id, "/history").path("items");
        assertThat(events).hasSize(4);
        assertThat(eventTypes(events)).containsExactly("RESTORED", "DEFINITION_UPDATED", "TESTS_UPDATED", "CONFIRMED");
        assertThat(events.get(0).path("restoredFrom").path("exerciseVersion").asLong()).isEqualTo(1);
        assertThat(events.get(0).path("restoredFrom").path("testVersion").asLong()).isEqualTo(1);
        for (int i = 1; i < 4; i++) assertThat(events.get(i).path("restoredFrom").isNull()).isTrue();
    }

    @Test
    void historyPaginationIsStableAcrossTimestampTiesAndNewerAppends() throws Exception {
        var owner = learner(); String id = confirmed(owner, "历史分页");
        for (int i = 1; i <= 4; i++) updateTests(owner, id, testsBody(1, i));
        jdbc.update("UPDATE exercise_history SET created_at = ? WHERE exercise_id = ?",
                Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")), id);
        List<String> expected = jdbc.queryForList(
                "SELECT history_id FROM exercise_history WHERE exercise_id = ? ORDER BY created_at DESC, history_id DESC", String.class, id);
        assertThat(read(owner, id, "/history").path("items").findValuesAsText("testVersion"))
                .containsExactly("5", "4", "3", "2", "1");
        JsonNode page = historyPage(owner, id, 2, null);
        List<String> actual = historyIds(page.path("items"));
        assertThat(page.path("hasMore").asBoolean()).isTrue();
        updateTests(owner, id, testsBody(1, 5));
        while (page.path("hasMore").asBoolean()) {
            page = historyPage(owner, id, 2, page.path("nextCursor").asText());
            actual.addAll(historyIds(page.path("items")));
        }
        assertThat(actual).containsExactlyElementsOf(expected).doesNotHaveDuplicates();
        assertThat(page.path("nextCursor").isNull()).isTrue();
        assertThat(read(owner, id, "/history").path("items")).hasSize(6);
    }

    @Test
    void historyCursorsAreBoundToOwnerExercisePageSizeAndRoute() throws Exception {
        var owner = learner(); var other = learner(); String id = confirmed(owner, "游标一");
        String another = confirmed(owner, "游标二"); String foreign = confirmed(other, "他人题");
        updateTests(owner, id, testsBody(1, 1));
        String cursor = historyPage(owner, id, 1, null).path("nextCursor").asText();
        for (MockHttpServletRequestBuilder request : List.of(
                auth(get(path(id, "/history")).param("limit", "2").param("cursor", cursor), owner),
                auth(get(path(another, "/history")).param("limit", "1").param("cursor", cursor), owner),
                auth(get(path(foreign, "/history")).param("limit", "1").param("cursor", cursor), other),
                auth(get("/api/exercises").param("limit", "1").param("cursor", cursor), owner),
                auth(get(path(id, "/history")).param("limit", "1").param("cursor", "x" + cursor), owner))) {
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        String listCursor = data(mvc.perform(auth(get("/api/exercises").param("limit", "1"), owner))
                .andExpect(status().isOk()).andReturn()).path("nextCursor").asText();
        mvc.perform(auth(get(path(id, "/history")).param("limit", "1").param("cursor", listCursor), owner))
                .andExpect(status().isBadRequest());
        mvc.perform(auth(get(path(id, "/history")).param("limit", "1").param("cursor", cursor), other))
                .andExpect(status().isNotFound());
    }

    @Test
    void historyRejectsInvalidLimitsDuplicateParametersAndRequestBodies() throws Exception {
        var owner = learner(); String id = confirmed(owner, "历史参数");
        for (String value : List.of("0", "101", "-1", "1.5", "null", "")) {
            mvc.perform(auth(get(path(id, "/history")).param("limit", value), owner)).andExpect(status().isBadRequest());
        }
        for (MockHttpServletRequestBuilder request : List.of(
                get(path(id, "/history")).param("limit", "1", "2"),
                get(path(id, "/history")).param("cursor", ""),
                get(path(id, "/history")).param("cursor", "x".repeat(2049)),
                get(path(id, "/history")).param("status", "CONFIRMED"),
                get(path(id, "/history")).contentType(MediaType.APPLICATION_JSON).content("{}"))) {
            mvc.perform(auth(request, owner)).andExpect(status().isBadRequest());
        }
    }

    @Test
    void restoreCopiesHistoryIntoNewVersionsWithoutOverwritingTheCurrentDraft() throws Exception {
        var owner = learner(); String id = confirmed(owner, "旧题意");
        JsonNode original = read(owner, id, "");
        updateTests(owner, id, testsBody(1, 1, testCase().put("expected", 3)));
        edit(owner, id, 2, "已确认的新题意"); confirm(owner, id, key(), confirmBody(3, 1L, 2L));
        edit(owner, id, 3, "仍在编辑的草稿");
        JsonNode draft = read(owner, id, "/draft");
        Instant lastPractice = Instant.parse("2026-01-01T12:00:00Z");
        jdbc.update("UPDATE exercise SET practice_status = 'USER_TESTS_MATCHED', last_practiced_at = ? WHERE exercise_id = ?",
                Timestamp.from(lastPractice), id);
        JsonNode restored = restore(owner, id, key(), restoreBody(1, 1, 2, 3));
        assertThat(restored.path("exerciseId").asText()).isEqualTo(id);
        assertThat(restored.path("exerciseVersion").asLong()).isEqualTo(3);
        assertThat(restored.path("testVersion").asLong()).isEqualTo(4);
        assertThat(restored.path("needsNewSubmission").asBoolean()).isTrue();
        assertThat(restored.path("restoredFrom").path("exerciseVersion").asLong()).isEqualTo(1);
        assertThat(restored.path("restoredFrom").path("testVersion").asLong()).isEqualTo(1);
        JsonNode current = read(owner, id, "");
        assertThat(current.path("title").asText()).isEqualTo("旧题意");
        assertThat(current.path("definition")).isEqualTo(original.path("definition"));
        assertThat(current.path("testSet").path("cases")).isEqualTo(original.path("testSet").path("cases"));
        assertThat(current.path("practiceStatus").asText()).isEqualTo("NOT_STARTED");
        assertThat(Instant.parse(current.path("lastPracticedAt").asText())).isEqualTo(lastPractice);
        assertThat(read(owner, id, "/draft")).isEqualTo(draft);
        assertThat(testsAt(owner, id, 1, 1)).isEqualTo(original.path("testSet"));
        for (String capability : List.of("compile", "run", "userTests", "trace", "prediction")) {
            assertThat(current.path("capabilities").path(capability).asBoolean()).isFalse();
        }
        assertCounts(id, 3, 4, 4);
    }

    @Test
    void restorePreservesUserModelAndObservationProvenance() throws Exception {
        var owner = learner(); String id = confirmed(owner, "恢复来源");
        seedModelSource(id, 1);
        String modelId = read(owner, id, "/tests").path("cases").get(0).path("caseId").asText();
        JsonNode source = updateTests(owner, id, testsBody(1, 1, testCase().put("caseId", modelId), testCase(), observation()));
        updateTests(owner, id, testsBody(1, 2));
        restore(owner, id, key(), restoreBody(1, 2, 1, 3));
        JsonNode restored = read(owner, id, "/tests");
        assertThat(restored.path("exerciseVersion").asLong()).isEqualTo(2);
        assertThat(restored.path("testVersion").asLong()).isEqualTo(4);
        assertThat(restored.path("cases")).isEqualTo(source.path("cases"));
        assertThat(restored.path("cases").get(0).path("expectedSource").asText()).isEqualTo("MODEL_SUGGESTED");
        assertThat(restored.path("cases").get(1).path("expectedSource").asText()).isEqualTo("USER");
        assertThat(restored.path("cases").get(2).path("verificationStatus").asText()).isEqualTo("UNVERIFIED");
    }

    @Test
    void confirmingAfterRestoreUsesTheUnchangedCandidateAndIncreasingGlobalVersions() throws Exception {
        var owner = learner(); String id = confirmed(owner, "最初题意");
        updateTests(owner, id, testsBody(1, 1));
        edit(owner, id, 2, "未确认候选");
        restore(owner, id, key(), restoreBody(1, 1, 1, 2));
        JsonNode result = confirm(owner, id, key(), confirmBody(3, 2L, 3L));
        assertThat(result.path("exerciseVersion").asLong()).isEqualTo(3);
        assertThat(result.path("testVersion").asLong()).isEqualTo(4);
        assertThat(result.path("definition").path("title").asText()).isEqualTo("未确认候选");
        assertThat(eventTypes(read(owner, id, "/history").path("items")))
                .containsExactly("DEFINITION_UPDATED", "RESTORED", "TESTS_UPDATED", "CONFIRMED");
    }

    @Test
    void restoreRequiresStrictPositiveVersionsExplicitConfirmationAndAKey() throws Exception {
        var owner = learner(); String id = confirmed(owner, "恢复校验");
        List<ObjectNode> invalid = new ArrayList<>();
        for (String field : List.of("fromExerciseVersion", "fromTestVersion", "baseExerciseVersion", "baseTestVersion", "confirmed")) {
            ObjectNode missing = restoreBody(1, 1, 1, 1); missing.remove(field); invalid.add(missing);
            invalid.add(restoreBody(1, 1, 1, 1).putNull(field));
        }
        invalid.add(restoreBody(0, 1, 1, 1)); invalid.add(restoreBody(1, 1, -1, 1));
        invalid.add(restoreBody(1, 1, 1, 1).put("confirmed", false));
        invalid.add(restoreBody(1, 1, 1, 1).put("confirmed", "true"));
        invalid.add(restoreBody(1, 1, 1, 1).put("fromTestVersion", "1"));
        invalid.add(restoreBody(1, 1, 1, 1).put("baseTestVersion", 1.5));
        invalid.add(restoreBody(1, 1, 1, 1).put("fromExerciseVersion", 9_007_199_254_740_992L));
        invalid.add(restoreBody(1, 1, 1, 1).put("needsNewSubmission", false));
        for (ObjectNode body : invalid) {
            mvc.perform(restoreRequest(owner, id, key(), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(auth(post(path(id, "/restore")), owner).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(restoreBody(1, 1, 1, 1)))).andExpect(status().isBadRequest());
        mvc.perform(restoreRequest(owner, id, "bad!", restoreBody(1, 1, 1, 1))).andExpect(status().isBadRequest());
        mvc.perform(restoreRequest(owner, id, key(), restoreBody(1, 1, 1, 1)).param("extra", "1"))
                .andExpect(status().isBadRequest());
        assertCounts(id, 1, 1, 1);
    }

    @Test
    void staleUpdatesAndInvalidRestorePairsCannotAdvanceCurrentPointers() throws Exception {
        var owner = learner(); String id = confirmed(owner, "基线冲突");
        updateTests(owner, id, testsBody(1, 1));
        for (ObjectNode body : List.of(testsBody(1, 1), testsBody(2, 2))) {
            mvc.perform(testsRequest(owner, id, body)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        }
        mvc.perform(restoreRequest(owner, id, key(), restoreBody(1, 1, 1, 1)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        for (ObjectNode body : List.of(restoreBody(2, 2, 1, 2), restoreBody(1, 9, 1, 2))) {
            mvc.perform(restoreRequest(owner, id, key(), body)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("TEST_VERSION_MISMATCH"));
        }
        assertCounts(id, 1, 2, 2);
    }

    @Test
    void restoreRetriesReplayTheOriginalResponseEvenAfterLaterChanges() throws Exception {
        var owner = learner(); String id = confirmed(owner, "恢复重试");
        updateTests(owner, id, testsBody(1, 1));
        String replayKey = key(); ObjectNode body = restoreBody(1, 1, 1, 2);
        JsonNode original = restore(owner, id, replayKey, body);
        updateTests(owner, id, testsBody(2, 3)); edit(owner, id, 2, "后来候选");
        ObjectNode reordered = mapper.createObjectNode().put("confirmed", true).put("baseTestVersion", 2)
                .put("baseExerciseVersion", 1).put("fromTestVersion", 1).put("fromExerciseVersion", 1);
        assertThat(restore(owner, id, replayKey, reordered)).isEqualTo(original);
        mvc.perform(restoreRequest(owner, id, replayKey, body.deepCopy().put("fromTestVersion", 2)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertThat(read(owner, id, "").path("currentTestVersion").asLong()).isEqualTo(4);
        assertCounts(id, 2, 4, 4);
    }

    @Test
    void restoreKeysAreScopedByOwnerExerciseAndActionAndExpireAfterTheirTtl() throws Exception {
        var owner = learner(); var other = learner(); String commonKey = key();
        String first = create(owner, "作用域一"); edit(owner, first, 1, "作用域一");
        confirm(owner, first, commonKey, confirmBody(2, null, null));
        String second = confirmed(owner, "作用域二"); String third = confirmed(other, "作用域三");
        for (String id : List.of(first, second)) {
            assertThat(restore(owner, id, commonKey, restoreBody(1, 1, 1, 1)).path("exerciseVersion").asLong()).isEqualTo(2);
        }
        assertThat(restore(other, third, commonKey, restoreBody(1, 1, 1, 1)).path("exerciseVersion").asLong()).isEqualTo(2);
        jdbc.update("UPDATE exercise_restore_requests SET expires_at = ? WHERE exercise_id = ?",
                Timestamp.from(Instant.now().minusSeconds(5)), first);
        assertThat(restore(owner, first, commonKey, restoreBody(1, 1, 2, 2)).path("exerciseVersion").asLong()).isEqualTo(3);
        assertCounts(first, 3, 3, 3);
    }

    @Test
    void concurrentSameKeyRestoresCreateOneVersionPairAndOneHistoryEvent() throws Exception {
        var owner = learner(); String id = confirmed(owner, "恢复并发");
        String replayKey = key(); ObjectNode body = restoreBody(1, 1, 1, 1);
        List<Callable<MvcResult>> calls = new ArrayList<>();
        for (int i = 0; i < 5; i++) calls.add(() -> mvc.perform(restoreRequest(owner, id, replayKey, body)).andReturn());
        List<MvcResult> results = together(calls); JsonNode first = data(results.getFirst());
        for (MvcResult result : results) {
            assertThat(result.getResponse().getStatus()).isEqualTo(201);
            assertThat(data(result)).isEqualTo(first);
        }
        assertCounts(id, 2, 2, 2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_restore_requests WHERE exercise_id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void competingTestReplacementsCannotBothUseTheSameBaseline() throws Exception {
        var owner = learner(); String id = confirmed(owner, "测试并发");
        List<MvcResult> results = together(List.of(
                () -> mvc.perform(testsRequest(owner, id, testsBody(1, 1))).andReturn(),
                () -> mvc.perform(testsRequest(owner, id, testsBody(1, 1, testCase().put("expected", 3)))).andReturn()));
        assertOneSuccessOneConflict(results);
        assertCounts(id, 1, 2, 2);
    }

    @Test
    void testReplacementAndRestoreCannotBothUseTheSameCurrentVersion() throws Exception {
        var owner = learner(); String id = confirmed(owner, "测试恢复竞争");
        List<MvcResult> results = together(List.of(
                () -> mvc.perform(testsRequest(owner, id, testsBody(1, 1))).andReturn(),
                () -> mvc.perform(restoreRequest(owner, id, key(), restoreBody(1, 1, 1, 1))).andReturn()));
        assertOneSuccessOneConflict(results);
        assertCounts(id, results.get(1).getResponse().getStatus() == 201 ? 2 : 1, 2, 2);
    }

    @Test
    void testReplacementAndReconfirmationCannotBothUseTheSameCurrentVersion() throws Exception {
        var owner = learner(); String id = confirmed(owner, "测试确认竞争");
        edit(owner, id, 2, "新的候选");
        List<MvcResult> results = together(List.of(
                () -> mvc.perform(testsRequest(owner, id, testsBody(1, 1))).andReturn(),
                () -> mvc.perform(confirmRequest(owner, id, key(), confirmBody(3, 1L, 1L))).andReturn()));
        assertOneSuccessOneConflict(results);
        assertCounts(id, results.get(1).getResponse().getStatus() == 201 ? 2 : 1, 2, 2);
    }

    @Test
    void restoreAndDraftEditCanBothSucceedWithoutOverwritingEachOther() throws Exception {
        var owner = learner(); String id = confirmed(owner, "确认快照");
        List<MvcResult> results = together(List.of(
                () -> mvc.perform(restoreRequest(owner, id, key(), restoreBody(1, 1, 1, 1))).andReturn(),
                () -> mvc.perform(editRequest(owner, id, 2, "新候选草稿")).andReturn()));
        assertThat(results.get(0).getResponse().getStatus()).isEqualTo(201);
        assertThat(results.get(1).getResponse().getStatus()).isEqualTo(200);
        assertThat(read(owner, id, "").path("title").asText()).isEqualTo("确认快照");
        assertThat(read(owner, id, "/draft").path("definition").path("title").asText()).isEqualTo("新候选草稿");
        assertThat(read(owner, id, "/draft").path("draftRevision").asLong()).isEqualTo(3);
        assertCounts(id, 2, 2, 2);
    }

    @Test
    void aHistoryWriteFailureRollsBackTestVersionsAndCurrentPointers() throws Exception {
        var owner = learner(); String id = confirmed(owner, "测试事务");
        JsonNode before = read(owner, id, "");
        jdbc.execute("ALTER TABLE exercise_history ADD CONSTRAINT fail_test_history CHECK (event_type <> 'TESTS_UPDATED')");
        try {
            mvc.perform(testsRequest(owner, id, testsBody(1, 1, testCase().put("expected", 3))))
                    .andExpect(status().isInternalServerError());
        } finally {
            jdbc.execute("ALTER TABLE exercise_history DROP CONSTRAINT fail_test_history");
        }
        assertThat(read(owner, id, "")).isEqualTo(before);
        assertCounts(id, 1, 1, 1);
        assertThat(updateTests(owner, id, testsBody(1, 1)).path("testVersion").asLong()).isEqualTo(2);
    }

    @Test
    void aHistoryWriteFailureRollsBackRestoreVersionsPointersAndIdempotency() throws Exception {
        var owner = learner(); String id = confirmed(owner, "恢复事务");
        JsonNode before = read(owner, id, ""); String replayKey = key(); ObjectNode body = restoreBody(1, 1, 1, 1);
        jdbc.execute("ALTER TABLE exercise_history ADD CONSTRAINT fail_restore_history CHECK (event_type <> 'RESTORED')");
        try {
            mvc.perform(restoreRequest(owner, id, replayKey, body)).andExpect(status().isInternalServerError());
        } finally {
            jdbc.execute("ALTER TABLE exercise_history DROP CONSTRAINT fail_restore_history");
        }
        assertThat(read(owner, id, "")).isEqualTo(before);
        assertCounts(id, 1, 1, 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_restore_requests WHERE exercise_id = ?", Integer.class, id)).isZero();
        assertThat(restore(owner, id, replayKey, body).path("exerciseVersion").asLong()).isEqualTo(2);
    }

    private Learner learner() {
        var response = sessions.create(key(), key(), new CreateSessionRequest("版本测试"));
        return new Learner(response.learnerId(), response.accessToken());
    }
    private String create(Learner owner, String title) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("title", title).put("rawStatement", "统计连续子数组。")
                .put("language", "java").put("entryMode", "JAVA_METHOD");
        return data(mvc.perform(auth(post("/api/exercises"), owner).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isCreated()).andReturn()).path("exerciseId").asText();
    }
    private String confirmed(Learner owner, String title) throws Exception {
        String id = create(owner, title); edit(owner, id, 1, title);
        ObjectNode body = confirmBody(2, null, null); ((ArrayNode) body.path("initialTests")).add(testCase());
        confirm(owner, id, key(), body); return id;
    }
    private ObjectNode definition(String title) throws Exception {
        return ((ObjectNode) mapper.readTree("""
                {"title":"placeholder","statement":"统计和为k的非空连续子数组。",
                 "entrySpec":{"mode":"JAVA_METHOD","className":"Solution","methodName":"countSubarrays",
                   "parameters":[{"name":"nums","type":"int[]"},{"name":"k","type":"int"}],"returnType":"int"},
                 "inputSchema":{"type":"object","properties":{
                   "nums":{"type":"array","minItems":0,"maxItems":200,"items":{"type":"integer","minimum":-1000,"maximum":1000}},
                   "k":{"type":"integer","minimum":-200000,"maximum":200000}},
                   "required":["nums","k"],"additionalProperties":false},
                 "outputSchema":{"type":"integer","minimum":0,"maximum":20100},
                 "constraints":["连续且非空"],"constraintsConfirmed":true,"constraintSchema":null}
                """)).put("title", title);
    }
    private ObjectNode testCase() {
        ObjectNode test = mapper.createObjectNode().put("expectedProvided", true).put("expected", 2).put("userConfirmed", true);
        ObjectNode input = test.putObject("input"); input.putArray("nums").add(1).add(1).add(1); input.put("k", 2);
        test.putObject("comparator").put("type", "EXACT_JSON").put("ignoreOneFinalNewline", false); return test;
    }
    private ObjectNode observation() { return testCase().put("expectedProvided", false).putNull("expected").put("userConfirmed", false); }
    private ObjectNode testsBody(long exerciseVersion, long testVersion, ObjectNode... cases) {
        ObjectNode body = mapper.createObjectNode().put("exerciseVersion", exerciseVersion).put("baseTestVersion", testVersion);
        ArrayNode values = body.putArray("cases"); for (ObjectNode value : cases) values.add(value); return body;
    }
    private ObjectNode restoreBody(long fromExercise, long fromTest, long baseExercise, long baseTest) {
        return mapper.createObjectNode().put("fromExerciseVersion", fromExercise).put("fromTestVersion", fromTest)
                .put("baseExerciseVersion", baseExercise).put("baseTestVersion", baseTest).put("confirmed", true);
    }
    private ObjectNode confirmBody(long revision, Long exercise, Long test) {
        ObjectNode body = mapper.createObjectNode().put("baseDraftRevision", revision).put("confirmed", true);
        if (exercise == null) body.putNull("baseExerciseVersion"); else body.put("baseExerciseVersion", exercise);
        if (test == null) body.putNull("baseTestVersion"); else body.put("baseTestVersion", test);
        body.putArray("initialTests"); return body;
    }
    private void edit(Learner owner, String id, long revision, String title) throws Exception {
        mvc.perform(editRequest(owner, id, revision, title)).andExpect(status().isOk());
    }
    private MockHttpServletRequestBuilder editRequest(Learner owner, String id, long revision, String title) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("baseDraftRevision", revision).put("title", title)
                .put("rawStatement", "正在编辑的题面。").putNull("extractionId"); body.set("definition", definition(title));
        return json(auth(put(path(id, "/draft")), owner), body);
    }
    private MockHttpServletRequestBuilder testsRequest(Learner owner, String id, ObjectNode body) throws Exception {
        return json(auth(put(path(id, "/tests")), owner), body);
    }
    private MockHttpServletRequestBuilder restoreRequest(Learner owner, String id, String key, ObjectNode body) throws Exception {
        return json(auth(post(path(id, "/restore")), owner).header("Idempotency-Key", key), body);
    }
    private MockHttpServletRequestBuilder confirmRequest(Learner owner, String id, String key, ObjectNode body) throws Exception {
        return json(auth(post(path(id, "/confirm")), owner).header("Idempotency-Key", key), body);
    }
    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, ObjectNode body) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }
    private JsonNode updateTests(Learner owner, String id, ObjectNode body) throws Exception {
        return data(mvc.perform(testsRequest(owner, id, body)).andExpect(status().isCreated()).andReturn());
    }
    private JsonNode restore(Learner owner, String id, String key, ObjectNode body) throws Exception {
        return data(mvc.perform(restoreRequest(owner, id, key, body)).andExpect(status().isCreated()).andReturn());
    }
    private JsonNode confirm(Learner owner, String id, String key, ObjectNode body) throws Exception {
        return data(mvc.perform(confirmRequest(owner, id, key, body)).andExpect(status().isCreated()).andReturn());
    }
    private JsonNode read(Learner owner, String id, String suffix) throws Exception {
        return data(mvc.perform(auth(get(path(id, suffix)), owner)).andExpect(status().isOk()).andReturn());
    }
    private JsonNode testsAt(Learner owner, String id, long exerciseVersion, long testVersion) throws Exception {
        return data(mvc.perform(auth(get(path(id, "/tests")).param("exerciseVersion", Long.toString(exerciseVersion))
                        .param("testVersion", Long.toString(testVersion)), owner)).andExpect(status().isOk()).andReturn());
    }
    private JsonNode historyPage(Learner owner, String id, int limit, String cursor) throws Exception {
        var request = auth(get(path(id, "/history")).param("limit", Integer.toString(limit)), owner);
        if (cursor != null) request.param("cursor", cursor);
        return data(mvc.perform(request).andExpect(status().isOk()).andReturn());
    }
    private JsonNode seedModelSource(String id, long testVersion) throws Exception {
        String stored = jdbc.queryForObject("SELECT case_json FROM test_case WHERE exercise_id = ? AND test_version = ? ORDER BY position_index LIMIT 1",
                String.class, id, testVersion);
        ObjectNode model = (ObjectNode) mapper.readTree(stored);
        model.put("expectedSource", "MODEL_SUGGESTED").put("suggestionId", "suggestion-original");
        jdbc.update("UPDATE test_case SET case_json = ? WHERE exercise_id = ? AND test_version = ? AND case_id = ?",
                mapper.writeValueAsString(model), id, testVersion, model.path("caseId").asText());
        return model;
    }
    private JsonNode data(MvcResult result) throws Exception { return mapper.readTree(result.getResponse().getContentAsByteArray()).path("data"); }
    private void assertCounts(String id, int definitions, int testSets, int history) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_version WHERE exercise_id = ?", Integer.class, id)).isEqualTo(definitions);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM personal_test_version WHERE exercise_id = ?", Integer.class, id)).isEqualTo(testSets);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_history WHERE exercise_id = ?", Integer.class, id)).isEqualTo(history);
    }
    private void assertOneSuccessOneConflict(List<MvcResult> results) throws Exception {
        assertThat(results.stream().map(r -> r.getResponse().getStatus()).toList()).containsExactlyInAnyOrder(201, 409);
        for (MvcResult result : results) if (result.getResponse().getStatus() == 409) {
            assertThat(mapper.readTree(result.getResponse().getContentAsByteArray()).path("code").asText()).isEqualTo("VERSION_CONFLICT");
        }
    }
    private List<MvcResult> together(List<Callable<MvcResult>> actions) throws Exception {
        var ready = new CountDownLatch(actions.size()); var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(actions.size())) {
            var futures = new ArrayList<java.util.concurrent.Future<MvcResult>>();
            for (var action : actions) futures.add(executor.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
                return action.call();
            }));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            var results = new ArrayList<MvcResult>();
            for (var future : futures) results.add(future.get(20, TimeUnit.SECONDS));
            return results;
        }
    }
    private static List<String> eventTypes(JsonNode events) {
        var result = new ArrayList<String>(); events.forEach(event -> result.add(event.path("eventType").asText())); return result;
    }
    private static List<String> historyIds(JsonNode events) {
        var result = new ArrayList<String>(); events.forEach(event -> result.add(event.path("historyId").asText())); return result;
    }
    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, Learner owner) {
        return request.header("Authorization", "Bearer " + owner.token());
    }
    private static String path(String id, String suffix) { return "/api/exercises/" + id + suffix; }
    private static String key() { return UUID.randomUUID().toString(); }
    private record Learner(String id, String token) {}
}
