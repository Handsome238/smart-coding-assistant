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
import java.util.Collections;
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
        "spring.datasource.url=jdbc:h2:mem:exercise-confirmation-tests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
class ExerciseConfirmationApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired SessionService sessions;

    @BeforeEach
    void clearData() {
        for (String table : List.of("exercise_restore_requests", "exercise_history", "exercise_confirmation_requests", "test_case", "personal_test_version",
                "exercise_version", "exercise_creation_requests", "exercise_draft", "exercise",
                "session_creation_requests", "learner_session")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    void confirmsSavedDefinitionWithComparableAndObservationCases() throws Exception {
        var owner = learner("题意确认作者");
        String id = prepared(owner, "连续子数组", methodDefinition("连续子数组"));
        ObjectNode request = confirmBody(2, null, null);
        cases(request).add(methodCase(true)).add(methodCase(false));
        JsonNode confirmed = confirm(owner, id, key(), request);
        assertThat(confirmed.path("exerciseId").asText()).isEqualTo(id);
        assertThat(confirmed.path("exerciseVersion").asLong()).isEqualTo(1);
        assertThat(confirmed.path("testVersion").asLong()).isEqualTo(1);
        assertThat(confirmed.path("definition")).isEqualTo(methodDefinition("连续子数组"));
        JsonNode testSet = confirmed.path("testSet");
        assertThat(testSet.path("exerciseVersion").asLong()).isEqualTo(1);
        assertThat(testSet.path("testVersion").asLong()).isEqualTo(1);
        assertThat(Instant.parse(testSet.path("createdAt").asText())).isNotNull();
        assertThat(testSet.path("cases")).hasSize(2);
        JsonNode compared = testSet.path("cases").get(0);
        assertThat(compared.path("caseId").asText()).matches("[A-Za-z0-9_-]{1,64}");
        assertThat(compared.path("expected").asInt()).isEqualTo(2);
        assertThat(compared.path("expectedSource").asText()).isEqualTo("USER");
        assertThat(compared.path("verificationStatus").asText()).isEqualTo("USER_CONFIRMED");
        assertThat(compared.path("comparisonEligible").asBoolean()).isTrue();
        assertExplicitNull(compared, "suggestionId");
        JsonNode observed = testSet.path("cases").get(1);
        assertThat(observed.path("caseId").asText()).isNotEqualTo(compared.path("caseId").asText());
        assertExplicitNull(observed, "expected", "expectedSource", "suggestionId");
        assertThat(observed.path("verificationStatus").asText()).isEqualTo("UNVERIFIED");
        assertThat(observed.path("comparisonEligible").asBoolean()).isFalse();
        assertUnavailable(confirmed.path("capabilities"));

        JsonNode view = getData(owner, "/api/exercises/" + id);
        assertThat(view.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(view.path("currentExerciseVersion").asLong()).isEqualTo(1);
        assertThat(view.path("currentTestVersion").asLong()).isEqualTo(1);
        assertThat(view.path("definition")).isEqualTo(confirmed.path("definition"));
        assertThat(view.path("testSet")).isEqualTo(testSet);
        assertThat(view.path("practiceStatus").asText()).isEqualTo("NOT_STARTED");
        assertExplicitNull(view, "lastPracticedAt");
        JsonNode list = data(mvc.perform(auth(get("/api/exercises").param("status", "CONFIRMED"), owner))
                .andExpect(status().isOk()).andReturn());
        assertThat(list.path("items")).hasSize(1);
        assertThat(list.path("items").get(0).path("exerciseId").asText()).isEqualTo(id);
        JsonNode capabilities = getData(owner, "/api/capabilities");
        assertThat(capabilities.path("features").path("exerciseConfirmation").asBoolean()).isTrue();
        assertThat(capabilities.path("features").path("customExercises").asBoolean()).isFalse();
        assertThat(capabilities.path("languages").get(0).path("run").asBoolean()).isFalse();
        assertCounts(id, 1, 1, 2);
    }

    @Test
    void emptyInitialTestsStillCreateAnExplicitEmptyVersion() throws Exception {
        var owner = learner("空测试作者");
        String id = prepared(owner, "暂不添加测试", mainDefinition("暂不添加测试"));
        JsonNode result = confirm(owner, id, key(), confirmBody(2, null, null));
        assertThat(result.path("testSet").path("cases")).isEmpty();
        assertThat(result.path("testSet").path("testVersion").asLong()).isEqualTo(1);
        assertCounts(id, 1, 1, 0);
        assertUnavailable(result.path("capabilities"));
        assertThat(getData(owner, "/api/exercises/" + id).path("practiceStatus").asText()).isEqualTo("NOT_STARTED");
    }

    @Test
    void editingThenReconfirmingPreservesTheOldDefinitionAndTestSet() throws Exception {
        var owner = learner("历史作者");
        String id = prepared(owner, "初版题意", methodDefinition("初版题意"));
        ObjectNode firstRequest = confirmBody(2, null, null);
        cases(firstRequest).add(methodCase(true));
        JsonNode first = confirm(owner, id, key(), firstRequest);
        ObjectNode nextDefinition = methodDefinition("重新确认题意").put("statement", "新的要求，但仍保留以前的记录。");
        edit(owner, id, 2, "草稿标题", nextDefinition);
        JsonNode beforeConfirm = getData(owner, "/api/exercises/" + id);
        assertThat(beforeConfirm.path("title").asText()).isEqualTo("初版题意");
        assertThat(beforeConfirm.path("definition")).isEqualTo(first.path("definition"));
        assertThat(beforeConfirm.path("testSet")).isEqualTo(first.path("testSet"));
        assertThat(getData(owner, "/api/exercises/" + id + "/draft").path("definition")).isEqualTo(nextDefinition);

        ObjectNode nextRequest = confirmBody(3, 1L, 1L);
        cases(nextRequest).add(methodCase(true).put("expected", 3));
        JsonNode second = confirm(owner, id, key(), nextRequest);
        assertThat(second.path("exerciseVersion").asLong()).isEqualTo(2);
        assertThat(second.path("testVersion").asLong()).isEqualTo(2);
        JsonNode current = getData(owner, "/api/exercises/" + id);
        assertThat(current.path("title").asText()).isEqualTo("重新确认题意");
        assertThat(current.path("definition")).isEqualTo(nextDefinition);
        JsonNode old = historical(owner, id, 1, 1);
        assertThat(old.path("title").asText()).isEqualTo("初版题意");
        assertThat(old.path("definition")).isEqualTo(first.path("definition"));
        assertThat(old.path("testSet")).isEqualTo(first.path("testSet"));
        assertThat(old.path("currentExerciseVersion").asLong()).isEqualTo(2);
        assertThat(old.path("currentTestVersion").asLong()).isEqualTo(2);
        assertCounts(id, 2, 2, 2);
    }

    @Test
    void confirmationAndHistoricalReadsRequireOwnership() throws Exception {
        var owner = learner("私人题作者");
        var other = learner("其他档案");
        String id = prepared(owner, "私人题目", methodDefinition("私人题目"));
        ObjectNode body = confirmBody(2, null, null);
        mvc.perform(post("/api/exercises/" + id + "/confirm").header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isUnauthorized());
        for (String target : List.of(id, "ex-does-not-exist")) {
            mvc.perform(confirmRequest(other, target, key(), body)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        assertCounts(id, 0, 0, 0);
        confirm(owner, id, key(), body);
        mvc.perform(auth(get("/api/exercises/" + id).param("exerciseVersion", "1").param("testVersion", "1"), other))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void requiresSavedDefinitionAndBothUserConfirmationsBeforeAnyWrite() throws Exception {
        var owner = learner("确认前置条件");
        String id = create(owner, "未整理");
        mvc.perform(confirmRequest(owner, id, key(), confirmBody(1, null, null)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EXERCISE_NOT_CONFIRMED"));
        edit(owner, id, 1, "尚未确认约束", methodDefinition("尚未确认约束").put("constraintsConfirmed", false));
        mvc.perform(confirmRequest(owner, id, key(), confirmBody(2, null, null)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        edit(owner, id, 2, "完整定义", methodDefinition("完整定义"));
        mvc.perform(confirmRequest(owner, id, key(), confirmBody(3, null, null).put("confirmed", false)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertCounts(id, 0, 0, 0);
        assertThat(getData(owner, "/api/exercises/" + id).path("status").asText()).isEqualTo("DRAFT");
    }

    @Test
    void rejectsStaleDraftAndVersionBaselinesWithoutAdvancingPointers() throws Exception {
        var owner = learner("版本基线");
        String id = prepared(owner, "基线题", methodDefinition("基线题"));
        for (ObjectNode invalid : List.of(confirmBody(1, null, null), confirmBody(2, 1L, 1L))) {
            mvc.perform(confirmRequest(owner, id, key(), invalid)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        }
        confirm(owner, id, key(), confirmBody(2, null, null));
        edit(owner, id, 2, "新草稿", methodDefinition("新草稿"));
        for (ObjectNode stale : List.of(confirmBody(2, 1L, 1L), confirmBody(3, null, null),
                confirmBody(3, 1L, 2L), confirmBody(3, 2L, 1L))) {
            mvc.perform(confirmRequest(owner, id, key(), stale)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        }
        assertCounts(id, 1, 1, 0);
        assertThat(getData(owner, "/api/exercises/" + id).path("currentExerciseVersion").asLong()).isEqualTo(1);
    }

    @Test
    void rejectsMissingNullableFieldsWrongTypesUnknownPropertiesAndQueries() throws Exception {
        var owner = learner("确认参数校验");
        String id = prepared(owner, "参数题", methodDefinition("参数题"));
        List<ObjectNode> invalid = new ArrayList<>();
        for (String field : List.of("baseDraftRevision", "baseExerciseVersion", "baseTestVersion", "confirmed", "initialTests")) {
            ObjectNode body = confirmBody(2, null, null); body.remove(field); invalid.add(body);
        }
        invalid.add(confirmBody(2, null, null).putNull("confirmed"));
        invalid.add(confirmBody(2, null, null).put("confirmed", "true"));
        invalid.add(confirmBody(2, null, null).put("confirmed", 1));
        invalid.add(confirmBody(2, null, null).putNull("initialTests"));
        invalid.add(confirmBody(2, null, null).put("baseDraftRevision", 2.5));
        invalid.add(confirmBody(2, null, null).put("baseDraftRevision", "2"));
        invalid.add(confirmBody(0, null, null));
        invalid.add(confirmBody(2, 0L, 0L));
        invalid.add(confirmBody(2, null, null).put("baseTestVersion", 1.5));
        invalid.add(confirmBody(2, null, null).put("baseExerciseVersion", "1"));
        invalid.add(confirmBody(2, null, null).put("ownerLearnerId", owner.id()));
        invalid.add(confirmBody(2, null, null).put("baseDraftRevision", 9_007_199_254_740_992L));
        for (ObjectNode body : invalid) {
            mvc.perform(confirmRequest(owner, id, key(), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(auth(post("/api/exercises/" + id + "/confirm"), owner)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(confirmBody(2, null, null))))
                .andExpect(status().isBadRequest());
        mvc.perform(confirmRequest(owner, id, "bad!", confirmBody(2, null, null))).andExpect(status().isBadRequest());
        mvc.perform(confirmRequest(owner, id, key(), confirmBody(2, null, null)).param("unexpected", "1"))
                .andExpect(status().isBadRequest());
        assertCounts(id, 0, 0, 0);
    }

    @Test
    void invalidCasesRollbackTheEntireConfirmation() throws Exception {
        var owner = learner("用例数据校验");
        String id = prepared(owner, "输入题", methodDefinition("输入题"));
        List<ObjectNode> invalid = new ArrayList<>();
        ObjectNode missing = methodCase(true); ((ObjectNode) missing.path("input")).remove("k"); invalid.add(missing);
        ObjectNode extra = methodCase(true); ((ObjectNode) extra.path("input")).put("extra", 1); invalid.add(extra);
        ObjectNode outOfRange = methodCase(true); ((ObjectNode) outOfRange.path("input")).put("k", 200001); invalid.add(outOfRange);
        ObjectNode wrongScalar = methodCase(true); ((ObjectNode) wrongScalar.path("input")).put("k", "1"); invalid.add(wrongScalar);
        ObjectNode nested = methodCase(true); ((ObjectNode) nested.path("input")).putArray("nums").addArray().add(1); invalid.add(nested);
        invalid.add(methodCase(true).put("expected", "2"));
        invalid.add(methodCase(true).put("expected", -1));
        for (ObjectNode badCase : invalid) {
            ObjectNode body = confirmBody(2, null, null);
            cases(body).add(methodCase(true)).add(badCase);
            mvc.perform(confirmRequest(owner, id, key(), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INPUT_INVALID"));
            assertCounts(id, 0, 0, 0);
        }
        assertThat(getData(owner, "/api/exercises/" + id).path("status").asText()).isEqualTo("DRAFT");
    }

    @Test
    void rejectsUnconfirmedExpectedValuesForgedSourcesAndUnknownCaseIds() throws Exception {
        var owner = learner("用例来源");
        String id = prepared(owner, "来源题", methodDefinition("来源题"));
        List<ObjectNode> invalid = new ArrayList<>();
        invalid.add(methodCase(true).put("userConfirmed", false));
        invalid.add(methodCase(true).putNull("expected"));
        invalid.add(methodCase(false).put("expected", 2));
        invalid.add(methodCase(true).put("expectedSource", "REVIEWED_REFERENCE"));
        invalid.add(methodCase(true).put("verificationStatus", "REVIEWED"));
        invalid.add(methodCase(true).put("comparisonEligible", true));
        invalid.add(methodCase(true).put("caseId", "uc-not-in-base"));
        ObjectNode wrongComparator = methodCase(true);
        ((ObjectNode) wrongComparator.path("comparator")).put("type", "EXACT_TEXT"); invalid.add(wrongComparator);
        for (String field : List.of("input", "expectedProvided", "expected", "comparator", "userConfirmed")) {
            ObjectNode missing = methodCase(true); missing.remove(field); invalid.add(missing);
        }
        for (ObjectNode badCase : invalid) {
            ObjectNode body = confirmBody(2, null, null); cases(body).add(badCase);
            mvc.perform(confirmRequest(owner, id, key(), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        ObjectNode model = confirmBody(2, null, null);
        cases(model).add(methodCase(true).put("suggestionId", "suggestion-unavailable"));
        mvc.perform(confirmRequest(owner, id, key(), model)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        assertCounts(id, 0, 0, 0);
    }

    @Test
    void replaysCanonicalNestedJsonEvenAfterLaterEditsAndConfirmation() throws Exception {
        var owner = learner("规范化幂等");
        String id = prepared(owner, "幂等题", methodDefinition("幂等题"));
        String key = key();
        ObjectNode body = confirmBody(2, null, null); cases(body).add(methodCase(true));
        JsonNode original = confirm(owner, id, key, body);
        JsonNode reordered = reverseObjects(body);
        JsonNode replay = data(mvc.perform(auth(post("/api/exercises/" + id + "/confirm"), owner)
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(reordered)))
                .andExpect(status().isCreated()).andReturn());
        assertThat(replay).isEqualTo(original);
        edit(owner, id, 2, "更新草稿", methodDefinition("更新草稿"));
        confirm(owner, id, key(), confirmBody(3, 1L, 1L));
        assertThat(confirm(owner, id, key, body)).isEqualTo(original);
        assertThat(getData(owner, "/api/exercises/" + id).path("currentExerciseVersion").asLong()).isEqualTo(2);
        ObjectNode changed = body.deepCopy(); ((ObjectNode) cases(changed).get(0)).put("expected", 3);
        mvc.perform(confirmRequest(owner, id, key, changed)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertCounts(id, 2, 2, 1);
    }

    @Test
    void confirmationKeysAreScopedByExerciseAndLearnerAndExpire() throws Exception {
        var owner = learner("幂等作用域");
        var other = learner("另一个作者");
        String firstId = prepared(owner, "第一题", methodDefinition("第一题"));
        String secondId = prepared(owner, "第二题", methodDefinition("第二题"));
        String otherId = prepared(other, "第三题", methodDefinition("第三题"));
        String commonKey = key();
        for (String id : List.of(firstId, secondId)) {
            assertThat(confirm(owner, id, commonKey, confirmBody(2, null, null)).path("exerciseId").asText()).isEqualTo(id);
        }
        assertThat(confirm(other, otherId, commonKey, confirmBody(2, null, null)).path("exerciseId").asText()).isEqualTo(otherId);
        jdbc.update("UPDATE exercise_confirmation_requests SET expires_at = ? WHERE exercise_id = ?",
                Timestamp.from(Instant.now().minusSeconds(5)), firstId);
        edit(owner, firstId, 2, "到期后新动作", methodDefinition("到期后新动作"));
        JsonNode next = confirm(owner, firstId, commonKey, confirmBody(3, 1L, 1L));
        assertThat(next.path("exerciseVersion").asLong()).isEqualTo(2);
        assertCounts(firstId, 2, 2, 0);
        assertCounts(secondId, 1, 1, 0);
        assertCounts(otherId, 1, 1, 0);
    }

    @Test
    void concurrentIdenticalConfirmationRetriesCreateOnePairOfVersions() throws Exception {
        var owner = learner("同时重试");
        String id = prepared(owner, "重试题", methodDefinition("重试题"));
        ObjectNode body = confirmBody(2, null, null); cases(body).add(methodCase(true));
        String key = key();
        List<Callable<MvcResult>> actions = new ArrayList<>();
        for (int i = 0; i < 6; i++) actions.add(() -> mvc.perform(confirmRequest(owner, id, key, body)).andReturn());
        List<MvcResult> results = together(actions);
        JsonNode first = data(results.getFirst());
        for (MvcResult result : results) {
            assertThat(result.getResponse().getStatus()).isEqualTo(201);
            assertThat(data(result)).isEqualTo(first);
        }
        assertCounts(id, 1, 1, 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_confirmation_requests WHERE exercise_id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void competingNewConfirmationActionsCannotBothUseTheSameBaseline() throws Exception {
        var owner = learner("同时确认");
        String id = prepared(owner, "并发题", methodDefinition("并发题"));
        ObjectNode body = confirmBody(2, null, null);
        List<MvcResult> results = together(List.of(
                () -> mvc.perform(confirmRequest(owner, id, key(), body)).andReturn(),
                () -> mvc.perform(confirmRequest(owner, id, key(), body)).andReturn()));
        assertThat(results.stream().map(r -> r.getResponse().getStatus()).toList()).containsExactlyInAnyOrder(201, 409);
        for (MvcResult result : results) if (result.getResponse().getStatus() == 409) {
            assertThat(mapper.readTree(result.getResponse().getContentAsByteArray()).path("code").asText()).isEqualTo("VERSION_CONFLICT");
        }
        assertCounts(id, 1, 1, 0);
    }

    @Test
    void racingDraftEditEitherPrecedesConfirmationOrLeavesItsSnapshotImmutable() throws Exception {
        var owner = learner("编辑确认竞争");
        String id = prepared(owner, "确认前定义", methodDefinition("确认前定义"));
        ObjectNode confirmation = confirmBody(2, null, null);
        ObjectNode edit = editBody(2, "后来编辑", methodDefinition("后来编辑"));
        List<MvcResult> results = together(List.of(
                () -> mvc.perform(confirmRequest(owner, id, key(), confirmation)).andReturn(),
                () -> mvc.perform(editRequest(owner, id, edit)).andReturn()));
        assertThat(results.get(1).getResponse().getStatus()).isEqualTo(200);
        assertThat(getData(owner, "/api/exercises/" + id + "/draft").path("draftRevision").asLong()).isEqualTo(3);
        int confirmationStatus = results.getFirst().getResponse().getStatus();
        assertThat(confirmationStatus).isIn(201, 409);
        if (confirmationStatus == 201) {
            assertThat(getData(owner, "/api/exercises/" + id).path("definition").path("title").asText()).isEqualTo("确认前定义");
            assertCounts(id, 1, 1, 0);
        } else {
            assertThat(mapper.readTree(results.getFirst().getResponse().getContentAsByteArray()).path("code").asText()).isEqualTo("VERSION_CONFLICT");
            assertThat(getData(owner, "/api/exercises/" + id).path("status").asText()).isEqualTo("DRAFT");
            assertCounts(id, 0, 0, 0);
        }
    }

    @Test
    void reconfirmationCanExplicitlyReuseKnownCasesButNeverSilentlyCarryTests() throws Exception {
        var owner = learner("重新确认用例");
        String id = prepared(owner, "原始题", methodDefinition("原始题"));
        ObjectNode firstBody = confirmBody(2, null, null); cases(firstBody).add(methodCase(true));
        JsonNode first = confirm(owner, id, key(), firstBody);
        String caseId = first.path("testSet").path("cases").get(0).path("caseId").asText();
        edit(owner, id, 2, "新题意", methodDefinition("新题意"));
        ObjectNode invalid = confirmBody(3, 1L, 1L); cases(invalid).add(methodCase(true).put("caseId", "uc-foreign"));
        mvc.perform(confirmRequest(owner, id, key(), invalid)).andExpect(status().isBadRequest());
        assertCounts(id, 1, 1, 1);
        ObjectNode secondBody = confirmBody(3, 1L, 1L); cases(secondBody).add(methodCase(true).put("caseId", caseId));
        JsonNode second = confirm(owner, id, key(), secondBody);
        assertThat(second.path("testSet").path("cases").get(0).path("caseId").asText()).isEqualTo(caseId);
        assertThat(second.path("testSet").path("cases").get(0).path("expectedSource").asText()).isEqualTo("USER");
        edit(owner, id, 3, "无初始测试", methodDefinition("无初始测试"));
        JsonNode third = confirm(owner, id, key(), confirmBody(4, 2L, 2L));
        assertThat(third.path("testSet").path("cases")).isEmpty();
        assertThat(historical(owner, id, 1, 1).path("testSet")).isEqualTo(first.path("testSet"));
        assertCounts(id, 3, 3, 2);
    }

    @Test
    void historicalVersionPairsMustExistAndBelongTogether() throws Exception {
        var owner = learner("历史组合校验");
        String id = prepared(owner, "版本一", methodDefinition("版本一"));
        confirm(owner, id, key(), confirmBody(2, null, null));
        edit(owner, id, 2, "版本二", methodDefinition("版本二"));
        confirm(owner, id, key(), confirmBody(3, 1L, 1L));
        for (long[] pair : List.of(new long[]{1, 2}, new long[]{2, 1}, new long[]{3, 3})) {
            mvc.perform(auth(get("/api/exercises/" + id).param("exerciseVersion", Long.toString(pair[0]))
                            .param("testVersion", Long.toString(pair[1])), owner))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TEST_VERSION_MISMATCH"));
        }
        mvc.perform(auth(get("/api/exercises/" + id).param("exerciseVersion", "1"), owner)).andExpect(status().isBadRequest());
        assertThat(historical(owner, id, 1, 1).path("title").asText()).isEqualTo("版本一");
        assertThat(historical(owner, id, 2, 2).path("title").asText()).isEqualTo("版本二");
    }

    @Test
    void caseAndPayloadLimitsFailWithoutLeavingPartialVersions() throws Exception {
        var owner = learner("测试容量校验");
        String id = prepared(owner, "文本输入", mainDefinition("文本输入"));
        ObjectNode tooMany = confirmBody(2, null, null);
        for (int i = 0; i < 31; i++) cases(tooMany).add(mainCase("x", "x"));
        mvc.perform(confirmRequest(owner, id, key(), tooMany)).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        ObjectNode largeInput = confirmBody(2, null, null); cases(largeInput).add(mainCase("x".repeat(16385), "x"));
        mvc.perform(confirmRequest(owner, id, key(), largeInput)).andExpect(status().isPayloadTooLarge());
        ObjectNode largeExpected = confirmBody(2, null, null); cases(largeExpected).add(mainCase("x", "x".repeat(65537)));
        mvc.perform(confirmRequest(owner, id, key(), largeExpected)).andExpect(status().isPayloadTooLarge());
        mvc.perform(auth(post("/api/exercises/" + id + "/confirm"), owner).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content("x".repeat(262145)))
                .andExpect(status().isPayloadTooLarge());
        assertCounts(id, 0, 0, 0);
    }

    private Learner learner(String name) {
        var created = sessions.create(key(), key(), new CreateSessionRequest(name));
        return new Learner(created.learnerId(), created.accessToken());
    }
    private String create(Learner owner, String title) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("title", title).put("rawStatement", "原始题面，后续手动整理。")
                .put("language", "java").put("entryMode", "JAVA_METHOD");
        return data(mvc.perform(auth(post("/api/exercises"), owner).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isCreated()).andReturn()).path("exerciseId").asText();
    }
    private String prepared(Learner owner, String title, ObjectNode definition) throws Exception {
        String id = create(owner, title);
        edit(owner, id, 1, title, definition);
        return id;
    }
    private JsonNode edit(Learner owner, String id, long revision, String title, ObjectNode definition) throws Exception {
        return data(mvc.perform(editRequest(owner, id, editBody(revision, title, definition)))
                .andExpect(status().isOk()).andReturn());
    }
    private ObjectNode editBody(long revision, String title, ObjectNode definition) {
        ObjectNode body = mapper.createObjectNode().put("baseDraftRevision", revision).put("title", title)
                .put("rawStatement", "手动编辑后的原始题面。").putNull("extractionId");
        body.set("definition", definition); return body;
    }
    private ObjectNode confirmBody(long revision, Long exerciseVersion, Long testVersion) {
        ObjectNode body = mapper.createObjectNode().put("baseDraftRevision", revision).put("confirmed", true);
        if (exerciseVersion == null) body.putNull("baseExerciseVersion"); else body.put("baseExerciseVersion", exerciseVersion);
        if (testVersion == null) body.putNull("baseTestVersion"); else body.put("baseTestVersion", testVersion);
        body.putArray("initialTests"); return body;
    }
    private ObjectNode methodDefinition(String title) throws Exception {
        ObjectNode definition = (ObjectNode) mapper.readTree("""
                {
                  "title":"placeholder","statement":"统计和为 k 的非空连续子数组。",
                  "entrySpec":{"mode":"JAVA_METHOD","className":"Solution","methodName":"countSubarrays",
                    "parameters":[{"name":"nums","type":"int[]"},{"name":"k","type":"int"}],"returnType":"int"},
                  "inputSchema":{"type":"object","properties":{
                    "nums":{"type":"array","minItems":0,"maxItems":200,"items":{"type":"integer","minimum":-1000,"maximum":1000}},
                    "k":{"type":"integer","minimum":-200000,"maximum":200000}},
                    "required":["nums","k"],"additionalProperties":false},
                  "outputSchema":{"type":"integer","minimum":0,"maximum":20100},
                  "constraints":["子数组连续且非空"],"constraintsConfirmed":true,"constraintSchema":null
                }
                """);
        return definition.put("title", title);
    }
    private ObjectNode mainDefinition(String title) throws Exception {
        ObjectNode definition = (ObjectNode) mapper.readTree("""
                {
                  "title":"placeholder","statement":"读取标准输入并输出结果。",
                  "entrySpec":{"mode":"JAVA_MAIN","className":"Main","methodName":"main",
                    "parameters":[{"name":"args","type":"String[]"}],"returnType":"void"},
                  "inputSchema":{"type":"object","properties":{"stdin":{"type":"string"}},
                    "required":["stdin"],"additionalProperties":false},
                  "outputSchema":{"type":"string"},"constraints":[],"constraintsConfirmed":true,"constraintSchema":null
                }
                """);
        return definition.put("title", title);
    }
    private ObjectNode methodCase(boolean expected) {
        ObjectNode value = mapper.createObjectNode();
        ObjectNode input = value.putObject("input"); input.putArray("nums").add(1).add(1).add(1); input.put("k", 2);
        value.put("expectedProvided", expected).put("userConfirmed", expected);
        if (expected) value.put("expected", 2); else value.putNull("expected");
        value.putObject("comparator").put("type", "EXACT_JSON").put("ignoreOneFinalNewline", false);
        return value;
    }
    private ObjectNode mainCase(String input, String expected) {
        ObjectNode value = mapper.createObjectNode(); value.putObject("input").put("stdin", input);
        value.put("expectedProvided", true).put("expected", expected).put("userConfirmed", true);
        value.putObject("comparator").put("type", "EXACT_TEXT").put("ignoreOneFinalNewline", true);
        return value;
    }
    private JsonNode confirm(Learner owner, String id, String key, ObjectNode body) throws Exception {
        return data(mvc.perform(confirmRequest(owner, id, key, body)).andExpect(status().isCreated()).andReturn());
    }
    private MockHttpServletRequestBuilder confirmRequest(Learner owner, String id, String key, ObjectNode body) throws Exception {
        return auth(post("/api/exercises/" + id + "/confirm"), owner).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }
    private MockHttpServletRequestBuilder editRequest(Learner owner, String id, ObjectNode body) throws Exception {
        return auth(put("/api/exercises/" + id + "/draft"), owner)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }
    private JsonNode historical(Learner owner, String id, long definitionVersion, long testVersion) throws Exception {
        return data(mvc.perform(auth(get("/api/exercises/" + id).param("exerciseVersion", Long.toString(definitionVersion))
                        .param("testVersion", Long.toString(testVersion)), owner)).andExpect(status().isOk()).andReturn());
    }
    private JsonNode getData(Learner owner, String path) throws Exception {
        return data(mvc.perform(auth(get(path), owner)).andExpect(status().isOk()).andReturn());
    }
    private JsonNode data(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }
    private JsonNode reverseObjects(JsonNode source) {
        if (source.isObject()) {
            ObjectNode result = mapper.createObjectNode();
            List<String> names = new ArrayList<>(); source.fieldNames().forEachRemaining(names::add);
            Collections.reverse(names);
            for (String name : names) result.set(name, reverseObjects(source.get(name)));
            return result;
        }
        if (source.isArray()) {
            ArrayNode result = mapper.createArrayNode(); source.forEach(value -> result.add(reverseObjects(value))); return result;
        }
        return source.deepCopy();
    }
    private List<MvcResult> together(List<Callable<MvcResult>> actions) throws Exception {
        var ready = new CountDownLatch(actions.size());
        var start = new CountDownLatch(1);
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
    private void assertCounts(String id, int definitions, int testSets, int cases) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_version WHERE exercise_id = ?", Integer.class, id)).isEqualTo(definitions);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM personal_test_version WHERE exercise_id = ?", Integer.class, id)).isEqualTo(testSets);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM test_case WHERE exercise_id = ?", Integer.class, id)).isEqualTo(cases);
    }
    private static void assertUnavailable(JsonNode capabilities) {
        for (String field : List.of("compile", "run", "userTests", "trace", "prediction")) {
            assertThat(capabilities.path(field).asBoolean()).as(field).isFalse();
        }
        assertThat(capabilities.path("counterexample").path("enabled").asBoolean()).isFalse();
    }
    private static void assertExplicitNull(JsonNode object, String... fields) {
        for (String field : fields) {
            assertThat(object.has(field)).as(field + " is present").isTrue();
            assertThat(object.get(field).isNull()).as(field + " is null").isTrue();
        }
    }
    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, Learner owner) {
        return request.header("Authorization", "Bearer " + owner.token());
    }
    private static ArrayNode cases(ObjectNode body) { return (ArrayNode) body.path("initialTests"); }
    private static String key() { return UUID.randomUUID().toString(); }
    private record Learner(String id, String token) {}
}
