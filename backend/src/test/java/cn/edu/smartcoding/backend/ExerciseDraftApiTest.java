package cn.edu.smartcoding.backend;

import cn.edu.smartcoding.backend.session.CreateSessionRequest;
import cn.edu.smartcoding.backend.session.SessionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
        "spring.datasource.url=jdbc:h2:mem:exercise-api-tests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
class ExerciseDraftApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired SessionService sessions;

    @BeforeEach
    void clearData() {
        jdbc.update("DELETE FROM exercise_creation_requests");
        jdbc.update("DELETE FROM exercise_draft");
        jdbc.update("DELETE FROM exercise");
        jdbc.update("DELETE FROM session_creation_requests");
        jdbc.update("DELETE FROM learner_session");
    }

    @Test
    void createsReadsAndEditsRawDraftWithoutConfirmingExercise() throws Exception {
        var owner = learner("草稿作者");
        String raw = "第一行原题面\r\n第二行保留空格  \n";
        ObjectNode request = createBody("连续子数组").put("rawStatement", raw);
        JsonNode created = create(owner, UUID.randomUUID().toString(), request);
        String id = created.path("exerciseId").asText();
        assertThat(id).matches("[A-Za-z0-9_-]{1,64}");
        assertThat(created.path("status").asText()).isEqualTo("DRAFT");
        assertThat(created.path("draftRevision").asLong()).isEqualTo(1);
        assertExplicitNull(created, "currentExerciseVersion", "currentTestVersion");
        assertThat(Instant.parse(created.path("createdAt").asText())).isNotNull();

        JsonNode view = getData(owner, "/api/exercises/" + id);
        assertThat(view.path("ownerLearnerId").asText()).isEqualTo(owner.id());
        assertThat(view.path("title").asText()).isEqualTo("连续子数组");
        assertThat(view.path("practiceStatus").asText()).isEqualTo("NOT_STARTED");
        assertExplicitNull(view, "definition", "testSet", "currentExerciseVersion",
                "currentTestVersion", "lastPracticedAt");
        for (String name : List.of("compile", "run", "userTests", "trace", "prediction")) {
            assertThat(view.path("capabilities").path(name).asBoolean()).isFalse();
        }
        assertThat(view.path("capabilities").path("counterexample").path("enabled").asBoolean()).isFalse();

        JsonNode draft = getData(owner, "/api/exercises/" + id + "/draft");
        assertThat(draft.path("rawStatement").asText()).isEqualTo(raw);
        assertExplicitNull(draft, "definition", "extractionId");
        ObjectNode edited = updateBody(1, "允许负数的连续子数组").put("rawStatement", "允许负数和零，统计非空连续子数组。");
        JsonNode changed = update(owner, id, edited);
        assertThat(changed.path("draftRevision").asLong()).isEqualTo(2);
        assertThat(changed.path("title").asText()).isEqualTo(edited.path("title").asText());
        assertThat(changed.path("rawStatement").asText()).isEqualTo(edited.path("rawStatement").asText());
        assertThat(getData(owner, "/api/exercises/" + id + "/draft")).isEqualTo(changed);

        JsonNode current = getData(owner, "/api/exercises/" + id);
        assertThat(current.path("title").asText()).isEqualTo(edited.path("title").asText());
        assertThat(current.path("draftRevision").asLong()).isEqualTo(2);
        assertThat(current.path("status").asText()).isEqualTo("DRAFT");
        assertExplicitNull(current, "definition", "testSet", "currentExerciseVersion", "currentTestVersion");
        JsonNode capabilities = getData(owner, "/api/capabilities");
        assertThat(capabilities.path("features").path("customExerciseDrafts").asBoolean()).isTrue();
        assertThat(capabilities.path("features").path("customExercises").asBoolean()).isFalse();
        assertThat(capabilities.path("features").path("exerciseExtraction").asBoolean()).isFalse();
    }

    @Test
    void savesAndClearsManualDefinitionAsCandidateOnly() throws Exception {
        var owner = learner("手动整理");
        String id = create(owner, UUID.randomUUID().toString(),
                createBody("原样输出").put("entryMode", "JAVA_MAIN")).path("exerciseId").asText();
        JsonNode definition = mapper.readTree("""
                {
                  "title":"原样输出", "statement":"读取标准输入并原样输出。",
                  "entrySpec":{"mode":"JAVA_MAIN","className":"Main","methodName":"main",
                    "parameters":[{"name":"args","type":"String[]"}],"returnType":"void"},
                  "inputSchema":{"type":"object","properties":{"stdin":{"type":"string","maxLength":20}},
                    "required":["stdin"],"additionalProperties":false},
                  "outputSchema":{"type":"string","maxLength":20},
                  "constraints":[],"constraintsConfirmed":false,"constraintSchema":null
                }
                """);
        ObjectNode request = updateBody(1, "原样输出");
        request.set("definition", definition);
        JsonNode updated = update(owner, id, request);
        assertThat(updated.path("definition")).isEqualTo(definition);
        assertThat(getData(owner, "/api/exercises/" + id + "/draft").path("definition")).isEqualTo(definition);
        assertExplicitNull(getData(owner, "/api/exercises/" + id), "definition", "testSet", "currentExerciseVersion");

        JsonNode cleared = update(owner, id, updateBody(2, "重新整理"));
        assertThat(cleared.path("draftRevision").asLong()).isEqualTo(3);
        assertExplicitNull(cleared, "definition", "extractionId");
    }

    @Test
    void protectsEveryDraftRouteAndHidesOtherLearnersResources() throws Exception {
        var owner = learner("作者");
        var other = learner("另一位同学");
        String id = create(owner, UUID.randomUUID().toString(), createBody("不可泄露的题目")).path("exerciseId").asText();
        for (String path : List.of("/api/exercises", "/api/exercises/" + id, "/api/exercises/" + id + "/draft")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/exercises").header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(createBody("无身份"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/exercises/" + id + "/draft").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(updateBody(1, "无身份"))))
                .andExpect(status().isUnauthorized());
        for (String path : List.of("/api/exercises/" + id, "/api/exercises/" + id + "/draft",
                "/api/exercises/ex-does-not-exist")) {
            var result = mvc.perform(auth(get(path), other)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND")).andReturn();
            assertThat(result.getResponse().getContentAsString()).doesNotContain("不可泄露的题目");
        }
        mvc.perform(updateRequest(other, id, updateBody(1, "尝试覆盖")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        JsonNode otherList = getData(other, "/api/exercises");
        assertThat(otherList.path("items")).isEmpty();
        assertThat(getData(owner, "/api/exercises/" + id + "/draft").path("title").asText())
                .isEqualTo("不可泄露的题目");
    }

    @Test
    void replaysCreationPerOwnerWithoutRevertingLaterEdits() throws Exception {
        var owner = learner("幂等作者");
        var other = learner("独立作者");
        String key = UUID.randomUUID().toString();
        ObjectNode request = createBody("初始标题");
        JsonNode first = create(owner, key, request);
        String id = first.path("exerciseId").asText();
        update(owner, id, updateBody(1, "已经修改"));
        String reordered = """
                { "entryMode":"JAVA_METHOD", "language":"java",
                  "rawStatement":"给定整数数组，计算指定结果。", "title":"初始标题" }
                """;
        JsonNode replay = data(mvc.perform(auth(post("/api/exercises"), owner)
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(reordered))
                .andExpect(status().isCreated()).andReturn());
        assertThat(replay).isEqualTo(first);
        assertThat(getData(owner, "/api/exercises/" + id + "/draft").path("title").asText()).isEqualTo("已经修改");
        mvc.perform(createRequest(owner, key, createBody("另一个请求")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertThat(create(other, key, request).path("exerciseId").asText()).isNotEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_draft", Integer.class)).isEqualTo(2);
    }

    @Test
    void expiredIdempotencyKeyMayCreateANewResource() throws Exception {
        var owner = learner("幂等到期");
        String key = UUID.randomUUID().toString();
        ObjectNode request = createBody("可重复发起的新动作");
        String firstId = create(owner, key, request).path("exerciseId").asText();
        jdbc.update("UPDATE exercise_creation_requests SET expires_at = ?", Timestamp.from(Instant.now().minusSeconds(5)));
        String nextId = create(owner, key, request).path("exerciseId").asText();
        assertThat(nextId).isNotEqualTo(firstId);
        assertThat(getData(owner, "/api/exercises/" + firstId).path("status").asText()).isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise", Integer.class)).isEqualTo(2);
    }

    @Test
    void simultaneousRetriesCreateOnlyOneExerciseAndOneDraft() throws Exception {
        var owner = learner("并发创建");
        String key = UUID.randomUUID().toString();
        ObjectNode request = createBody("同一次创建");
        var ready = new CountDownLatch(4);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Future<JsonNode>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    return create(owner, key, request);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var ids = new HashSet<String>();
            for (var future : futures) ids.add(future.get(20, TimeUnit.SECONDS).path("exerciseId").asText());
            assertThat(ids).hasSize(1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_draft", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_creation_requests", Integer.class)).isEqualTo(1);
    }

    @Test
    void onlyOneConcurrentEditCanUseTheSameRevision() throws Exception {
        var owner = learner("并发编辑");
        String id = create(owner, UUID.randomUUID().toString(), createBody("初始标题")).path("exerciseId").asText();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        List<MvcResult> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (String title : List.of("编辑甲", "编辑乙")) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    return mvc.perform(updateRequest(owner, id, updateBody(1, title))).andReturn();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var future : futures) results.add(future.get(20, TimeUnit.SECONDS));
        }
        assertThat(results.stream().map(result -> result.getResponse().getStatus()).sorted().toList())
                .containsExactly(200, 409);
        JsonNode winner = data(results.stream().filter(result -> result.getResponse().getStatus() == 200).findFirst().orElseThrow());
        MvcResult rejected = results.stream().filter(result -> result.getResponse().getStatus() == 409).findFirst().orElseThrow();
        assertThat(mapper.readTree(rejected.getResponse().getContentAsString()).path("code").asText()).isEqualTo("VERSION_CONFLICT");
        assertThat(winner.path("draftRevision").asLong()).isEqualTo(2);
        assertThat(getData(owner, "/api/exercises/" + id + "/draft")).isEqualTo(winner);
        assertThat(getData(owner, "/api/exercises/" + id).path("title")).isEqualTo(winner.path("title"));
        mvc.perform(updateRequest(owner, id, updateBody(1, "迟到写入")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        assertThat(getData(owner, "/api/exercises/" + id + "/draft")).isEqualTo(winner);
    }

    @Test
    void requiresKnownFieldsTypesAndIdempotencyHeadersOnCreate() throws Exception {
        var owner = learner("输入校验");
        List<ObjectNode> invalid = new ArrayList<>();
        for (String field : List.of("title", "rawStatement", "language", "entryMode")) {
            ObjectNode missing = createBody("题目");
            missing.remove(field);
            invalid.add(missing);
            invalid.add(createBody("题目").putNull(field));
        }
        invalid.add(createBody("题目").put("ownerLearnerId", "l-forged"));
        invalid.add(createBody("题目").put("title", 123));
        invalid.add(createBody("题目").put("rawStatement", true));
        invalid.add(createBody(""));
        invalid.add(createBody("   "));
        invalid.add(createBody("题目").put("rawStatement", "\n\t"));
        invalid.add(createBody("题目").put("language", "python"));
        invalid.add(createBody("题目").put("entryMode", "EXPLAIN_ONLY"));
        for (ObjectNode request : invalid) {
            mvc.perform(createRequest(owner, UUID.randomUUID().toString(), request))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(auth(post("/api/exercises"), owner).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(createBody("缺少请求键"))))
                .andExpect(status().isBadRequest());
        mvc.perform(createRequest(owner, "bad!", createBody("错误请求键"))).andExpect(status().isBadRequest());
        mvc.perform(createRequest(owner, UUID.randomUUID().toString(), createBody("C 练习").put("language", "c")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise", Integer.class)).isZero();
    }

    @Test
    void enforcesTextLimitsInUnicodeCodePointsAndKeepsRejectedWritesAtomic() throws Exception {
        var owner = learner("长度边界");
        ObjectNode boundary = createBody("🙂".repeat(100)).put("rawStatement", "题".repeat(20000));
        String id = create(owner, UUID.randomUUID().toString(), boundary).path("exerciseId").asText();
        assertThat(getData(owner, "/api/exercises/" + id + "/draft").path("title").asText()).isEqualTo(boundary.path("title").asText());
        for (ObjectNode request : List.of(createBody("题".repeat(101)),
                createBody("题目").put("rawStatement", "题".repeat(20001)))) {
            mvc.perform(createRequest(owner, UUID.randomUUID().toString(), request))
                    .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        }
        mvc.perform(updateRequest(owner, id, updateBody(1, "题".repeat(101))))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(updateRequest(owner, id, updateBody(1, "题目").put("rawStatement", "题".repeat(20001))))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(auth(post("/api/exercises"), owner).header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("x".repeat(262145)))
                .andExpect(status().isPayloadTooLarge());
        assertThat(getData(owner, "/api/exercises/" + id + "/draft").path("draftRevision").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise", Integer.class)).isEqualTo(1);
    }

    @Test
    void requiresNullablePutFieldsAndRejectsInvalidRevisionsOrUnimplementedExtraction() throws Exception {
        var owner = learner("修改校验");
        String id = create(owner, UUID.randomUUID().toString(), createBody("原始标题")).path("exerciseId").asText();
        List<ObjectNode> invalid = new ArrayList<>();
        for (String field : List.of("baseDraftRevision", "title", "rawStatement", "definition", "extractionId")) {
            ObjectNode request = updateBody(1, "修改");
            request.remove(field);
            invalid.add(request);
        }
        invalid.add(updateBody(0, "修改"));
        invalid.add(updateBody(-1, "修改"));
        invalid.add(updateBody(9007199254740992L, "修改"));
        invalid.add(updateBody(1, "修改").put("baseDraftRevision", "1"));
        invalid.add(updateBody(1, "修改").put("baseDraftRevision", 1.5));
        invalid.add(updateBody(1, "修改").put("baseDraftRevision", true));
        invalid.add(updateBody(1, "修改").putNull("baseDraftRevision"));
        invalid.add(updateBody(1, "修改").put("status", "CONFIRMED"));
        invalid.add(updateBody(1, "修改").put("definition", 42));
        ObjectNode emptyDefinition = updateBody(1, "修改");
        emptyDefinition.set("definition", mapper.createObjectNode());
        invalid.add(emptyDefinition);
        for (ObjectNode request : invalid) {
            mvc.perform(updateRequest(owner, id, request))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(updateRequest(owner, id, updateBody(1, "应用模型结果").put("extractionId", "ext-unavailable")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        JsonNode unchanged = getData(owner, "/api/exercises/" + id + "/draft");
        assertThat(unchanged.path("draftRevision").asLong()).isEqualTo(1);
        assertThat(unchanged.path("title").asText()).isEqualTo("原始标题");
    }

    @Test
    void filtersOwnListByStatusAndLiteralTitleSubstring() throws Exception {
        var owner = learner("标题查询");
        var other = learner("其他档案");
        JsonNode empty = getData(owner, "/api/exercises");
        assertThat(empty.path("items")).isEmpty();
        assertThat(empty.path("hasMore").asBoolean()).isFalse();
        assertExplicitNull(empty, "nextCursor");
        create(owner, UUID.randomUUID().toString(), createBody("数组百分比 50% 与 a_b\\路径"));
        create(owner, UUID.randomUUID().toString(), createBody("数组普通匹配 50X 与 axb"));
        create(other, UUID.randomUUID().toString(), createBody("数组百分比 50% 与 a_b\\路径"));
        for (String query : List.of("%", "_", "\\", "a_b", "50%")) {
            JsonNode page = data(mvc.perform(auth(get("/api/exercises").param("q", query), owner))
                    .andExpect(status().isOk()).andReturn());
            assertThat(page.path("items")).hasSize(1);
            assertThat(page.path("items").get(0).path("title").asText()).contains(query);
        }
        JsonNode drafted = data(mvc.perform(auth(get("/api/exercises").param("q", "数组").param("status", "DRAFT"), owner))
                .andExpect(status().isOk()).andReturn());
        assertThat(drafted.path("items")).hasSize(2);
        JsonNode confirmed = data(mvc.perform(auth(get("/api/exercises").param("status", "CONFIRMED"), owner))
                .andExpect(status().isOk()).andReturn());
        assertThat(confirmed.path("items")).isEmpty();
        JsonNode literalSql = data(mvc.perform(auth(get("/api/exercises").param("q", "' OR 1=1 --"), owner))
                .andExpect(status().isOk()).andReturn());
        assertThat(literalSql.path("items")).isEmpty();
    }

    @Test
    void pagesStableTimestampTiesWithoutRepeatingOrSkippingIds() throws Exception {
        var owner = learner("稳定分页");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(create(owner, UUID.randomUUID().toString(), createBody("分页题 " + i)).path("exerciseId").asText());
        }
        jdbc.update("UPDATE exercise SET updated_at = ?", Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")));
        ids.sort(Comparator.reverseOrder());
        List<String> actual = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            var request = auth(get("/api/exercises").param("limit", "2"), owner);
            if (cursor != null) request.param("cursor", cursor);
            JsonNode page = data(mvc.perform(request).andExpect(status().isOk()).andReturn());
            for (JsonNode item : page.path("items")) {
                actual.add(item.path("exerciseId").asText());
                assertExplicitNull(item, "currentExerciseVersion", "currentTestVersion", "lastPracticedAt");
                assertThat(item.path("practiceStatus").asText()).isEqualTo("NOT_STARTED");
            }
            pages++;
            assertThat(pages).isLessThanOrEqualTo(3);
            if (page.path("hasMore").asBoolean()) {
                assertThat(page.path("nextCursor").isTextual()).isTrue();
                cursor = page.path("nextCursor").asText();
                assertThat(cursor).isNotBlank();
            } else {
                assertExplicitNull(page, "nextCursor");
                cursor = null;
            }
        } while (cursor != null);
        assertThat(actual).containsExactlyElementsOf(ids);
        assertThat(pages).isEqualTo(3);
    }

    @Test
    void bindsCursorToOwnerFilterAndLimitAndRejectsTampering() throws Exception {
        var owner = learner("游标作者");
        var other = learner("游标他人");
        for (int i = 0; i < 3; i++) create(owner, UUID.randomUUID().toString(), createBody("数组 " + i));
        JsonNode first = data(mvc.perform(auth(get("/api/exercises").param("q", "数组")
                        .param("status", "DRAFT").param("limit", "1"), owner))
                .andExpect(status().isOk()).andReturn());
        String cursor = first.path("nextCursor").asText();
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        List<MockHttpServletRequestBuilder> invalid = List.of(
                auth(get("/api/exercises").param("q", "数组").param("status", "DRAFT").param("limit", "1").param("cursor", cursor), other),
                auth(get("/api/exercises").param("q", "改变").param("status", "DRAFT").param("limit", "1").param("cursor", cursor), owner),
                auth(get("/api/exercises").param("q", "数组").param("status", "CONFIRMED").param("limit", "1").param("cursor", cursor), owner),
                auth(get("/api/exercises").param("q", "数组").param("status", "DRAFT").param("limit", "2").param("cursor", cursor), owner),
                auth(get("/api/exercises").param("q", "数组").param("status", "DRAFT").param("limit", "1").param("cursor", cursor + "!"), owner));
        for (var request : invalid) {
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void rejectsUnknownRepeatedAndInvalidQueriesWithoutTreatingDraftAsConfirmedHistory() throws Exception {
        var owner = learner("查询校验");
        String id = create(owner, UUID.randomUUID().toString(), createBody("查询对象")).path("exerciseId").asText();
        List<MockHttpServletRequestBuilder> invalid = new ArrayList<>();
        for (String limit : List.of("0", "101", "-1", "1.5", "null", "", "2147483648")) {
            invalid.add(auth(get("/api/exercises").param("limit", limit), owner));
        }
        for (String query : List.of("", "  ", "题".repeat(101))) {
            invalid.add(auth(get("/api/exercises").param("q", query), owner));
        }
        invalid.add(auth(get("/api/exercises").param("status", "PUBLISHED"), owner));
        invalid.add(auth(get("/api/exercises").param("learnerId", owner.id()), owner));
        invalid.add(auth(get("/api/exercises").param("limit", "1", "2"), owner));
        invalid.add(auth(get("/api/exercises").param("q", "一", "二"), owner));
        invalid.add(auth(get("/api/exercises").param("cursor", "not-a-valid-cursor"), owner));
        invalid.add(auth(get("/api/exercises/" + id).param("unknown", "1"), owner));
        invalid.add(auth(get("/api/exercises/" + id).param("exerciseVersion", "1"), owner));
        invalid.add(auth(get("/api/exercises/" + id).param("exerciseVersion", "1").param("testVersion", "1"), owner));
        invalid.add(auth(get("/api/exercises/" + id + "/draft").param("revision", "1"), owner));
        for (var request : invalid) {
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(auth(get("/api/exercises"), owner).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(updateRequest(owner, id, updateBody(1, "额外参数")).param("extra", "1"))
                .andExpect(status().isBadRequest());
        mvc.perform(createRequest(owner, UUID.randomUUID().toString(), createBody("额外参数")).param("extra", "1"))
                .andExpect(status().isBadRequest());
    }

    private Learner learner(String name) {
        var created = sessions.create(UUID.randomUUID().toString(), UUID.randomUUID().toString(), new CreateSessionRequest(name));
        return new Learner(created.learnerId(), created.accessToken());
    }

    private ObjectNode createBody(String title) {
        return mapper.createObjectNode().put("title", title).put("rawStatement", "给定整数数组，计算指定结果。")
                .put("language", "java").put("entryMode", "JAVA_METHOD");
    }

    private ObjectNode updateBody(long revision, String title) {
        return mapper.createObjectNode().put("baseDraftRevision", revision).put("title", title)
                .put("rawStatement", "更新后的题面。").putNull("definition").putNull("extractionId");
    }

    private JsonNode create(Learner owner, String key, ObjectNode request) throws Exception {
        return data(mvc.perform(createRequest(owner, key, request)).andExpect(status().isCreated()).andReturn());
    }

    private JsonNode update(Learner owner, String id, ObjectNode request) throws Exception {
        return data(mvc.perform(updateRequest(owner, id, request)).andExpect(status().isOk()).andReturn());
    }

    private JsonNode getData(Learner owner, String path) throws Exception {
        return data(mvc.perform(auth(get(path), owner)).andExpect(status().isOk()).andReturn());
    }

    private MockHttpServletRequestBuilder createRequest(Learner owner, String key, ObjectNode body) throws Exception {
        return auth(post("/api/exercises"), owner).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }

    private MockHttpServletRequestBuilder updateRequest(Learner owner, String id, ObjectNode body) throws Exception {
        return auth(put("/api/exercises/" + id + "/draft"), owner)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, Learner owner) {
        return request.header("Authorization", "Bearer " + owner.token());
    }

    private JsonNode data(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }

    private static void assertExplicitNull(JsonNode node, String... fields) {
        for (String field : fields) {
            assertThat(node.has(field)).as("required response field %s", field).isTrue();
            assertThat(node.get(field).isNull()).as("response field %s", field).isTrue();
        }
    }

    private record Learner(String id, String token) {}
}
