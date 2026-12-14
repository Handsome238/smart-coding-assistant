package cn.edu.smartcoding.backend;

import static cn.edu.smartcoding.backend.common.Fields.CONTEXT;
import static cn.edu.smartcoding.backend.common.Fields.context;
import static cn.edu.smartcoding.backend.common.Fields.select;
import static cn.edu.smartcoding.backend.common.Fields.str;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import cn.edu.smartcoding.backend.problem.ProblemCatalog;
import cn.edu.smartcoding.backend.runner.CounterexampleStrategy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** E contract tests exercise the real HTTP clients and persistence, with deterministic peer responses. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:evaluation_contract;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver",
        "app.runner.enabled=true", "app.runner.service-token=e-test-only", "app.runner.trace-enabled=true",
        "app.model.enabled=true", "app.model.api-key=e-test-only", "app.model.name=fixture"
})
@AutoConfigureMockMvc
class EvaluationContractRegressionTest extends WorkspaceRequests {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BINARY = "binary-search-01";
    private static final String STRATEGY = "sorted-distinct-array-v1";
    private static final String BUG = solution("cases/subarray-count-bug");
    private static final String PREFIX_SUM = solution("cases/subarray-count-prefix-sum");
    private static final String MISSED_ENDPOINT = solution("counterexample/binary-search-01/bug-strict-less");
    private static final String LEFT_MID = solution("counterexample/binary-search-01/bug-left-mid-loop");
    private static final String SEARCH = solution("counterexample/binary-search-01/reference");
    private static final ObjectNode SUBARRAY = method("ex-101_countSubarrays", "统计和为 k 的非空连续子数组个数，允许负数",
            "countSubarrays", "int", "int[] nums", "int k");
    private static final ObjectNode BINARY_SEARCH = method("二分查找", "在严格递增数组中查找目标的下标",
            "search", "int", "int[] nums", "int target");
    private static final ObjectNode ECHO = object("""
            {"title":"回显","statement":"回显输入","constraints":[],"constraintsConfirmed":true,"constraintSchema":null,
             "entrySpec":{"mode":"JAVA_MAIN","className":"Main","methodName":"main","returnType":"void",
                          "parameters":[{"name":"args","type":"String[]"}]},
             "inputSchema":{"type":"object","required":["stdin"],"additionalProperties":false,
                            "properties":{"stdin":{"type":"string"}}},"outputSchema":{"type":"string"}}
            """);
    private static final ObjectNode FIRST = object("{\"nums\":[1,-1,1],\"k\":1}");
    private static final ObjectNode ZEROS = object("{\"nums\":[0,0],\"k\":0}");
    private static final ObjectNode SAMPLE = object("{\"nums\":[1,3,5],\"target\":3}");
    private static final ObjectNode ENDPOINT = object("{\"nums\":[1,3],\"target\":3}");

    private static String solution(String directory) {
        Path root = Files.isDirectory(Path.of("evaluation")) ? Path.of("evaluation") : Path.of("../evaluation");
        try {
            return Files.readString(root.resolve("fixtures/java").resolve(directory).resolve("Solution.java"))
                    .replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ObjectNode object(String source) {
        try {
            return JSON.readValue(source, ObjectNode.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ObjectNode method(String title, String statement, String name, String result, String... parameters) {
        var def = JSON.createObjectNode().put("title", title).put("statement", statement)
                .put("constraintsConfirmed", true).putNull("constraintSchema");
        def.putArray("constraints");
        var args = def.putObject("entrySpec").put("mode", "JAVA_METHOD").put("className", "Solution")
                .put("methodName", name).put("returnType", result).putArray("parameters");
        var schema = def.putObject("inputSchema").put("type", "object").put("additionalProperties", false);
        var required = schema.putArray("required");
        var properties = schema.putObject("properties");
        for (String parameter : parameters) {
            String[] parts = parameter.split(" ");
            args.addObject().put("name", parts[1]).put("type", parts[0]);
            required.add(parts[1]);
            properties.set(parts[1], intSchema(parts[0]));
        }
        def.set("outputSchema", intSchema(result));
        return def;
    }

    private static ObjectNode intSchema(String type) {
        return switch (type) {
            case "int" -> object("{\"type\":\"integer\"}");
            case "int[]" -> object("{\"type\":\"array\",\"items\":{\"type\":\"integer\"}}");
            default -> throw new IllegalArgumentException(type);
        };
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SearchConfiguration {
        @Bean
        CounterexampleStrategy reviewedBinarySearch() {
            return new CounterexampleStrategy() {
                @Override public String name() { return STRATEGY; }
                @Override public boolean supports(ProblemCatalog.Problem problem) {
                    return BINARY.equals(problem.id()) && STRATEGY.equals(problem.metadata().path("strategySet").asText())
                            && "REVIEWED".equals(problem.metadata().at("/oracle/oracleStatus").asText())
                            && "REVIEWED_REFERENCE".equals(problem.metadata().at("/oracle/oracleType").asText());
                }
                @Override public boolean cancel(String taskId) { return true; }

                @Override
                public ObjectNode search(ProblemCatalog.Problem problem, ObjectNode submission, String taskId,
                                         String seed, Instant deadline) {
                    if ("101".equals(seed)) {
                        return object("""
                                {"found":true,"input":{"nums":[1,3],"target":3},"expected":1,
                                 "actual":{"executionStatus":"TIME_LIMIT","value":null,"stderr":""},
                                 "failureVerdict":"TIME_LIMIT","failureSignature":"TIME_LIMIT:ordinary-run",
                                 "confirmations":2,"candidatesTried":8,"stopReason":"FOUND",
                                 "shrink":{"beforeSize":6,"afterSize":2,"attempts":5,"metric":"nums.length"}}
                                """);
                    }
                    return object("""
                            {"found":false,"input":null,"expected":null,"actual":null,
                             "failureVerdict":null,"failureSignature":null,"confirmations":0,
                             "candidatesTried":8,"stopReason":"EXHAUSTED",
                             "shrink":{"beforeSize":null,"afterSize":null,"attempts":0,"metric":"nums.length"}}
                            """);
                }
            };
        }
    }

    @Autowired JdbcTemplate db;

    @BeforeAll
    static void publishBinarySearch(@Autowired JdbcTemplate db) {
        var metadata = object("""
                {"strictlyIncreasing":["nums"],"template":"class Solution {}","difficulty":"BASIC","topics":["search"],
                 "strategySet":"sorted-distinct-array-v1",
                 "oracle":{"oracleId":"binary-search-reference","oracleVersion":1,
                           "oracleType":"REVIEWED_REFERENCE","oracleStatus":"REVIEWED"},
                 "inputDomain":{"sourceType":"CURATED","resourceId":"binary-search-01",
                                "resourceVersion":1,"constraintVersion":1}}
                """);
        var suite = JSON.createArrayNode().add(reviewedCase("sample", "PUBLIC", SAMPLE, 1))
                .add(reviewedCase("endpoint", "HIDDEN", ENDPOINT, 1));
        publish(db, BINARY, BINARY_SEARCH, metadata, suite,
                JSON.createObjectNode().put("source", SEARCH).put("explanation", "排除已比较的中点"));
        // Outputs are keyed by source and input. Editing a user's expected value never changes them.
        for (var input : List.of(FIRST, ZEROS)) {
            returns(BUG, input, 2);
            returns(PREFIX_SUM, input, 3);
        }
        returns(MISSED_ENDPOINT, SAMPLE, 1);
        returns(MISSED_ENDPOINT, ENDPOINT, -1);
        returns(SEARCH, SAMPLE, 1);
        returns(SEARCH, ENDPOINT, 1);
    }

    private static void publish(JdbcTemplate db, String id, ObjectNode definition, ObjectNode metadata,
                                ArrayNode cases, ObjectNode reference) {
        db.update("""
                INSERT INTO published_problem
                (problem_id, problem_version, test_version, definition_json, metadata_json, suite_json, reference_json)
                VALUES (?, 1, 1, ?, ?, ?, ?)
                """, id, definition.toString(), metadata.toString(), cases.toString(), reference.toString());
    }

    private static ObjectNode reviewedCase(String id, String visibility, JsonNode input, Object expected) {
        var row = JSON.createObjectNode().put("caseId", id).put("visibility", visibility);
        row.set("input", input);
        row.set("expected", JSON.valueToTree(expected));
        row.putObject("comparator").put("type", "EXACT_JSON").put("ignoreOneFinalNewline", false);
        return row;
    }

    private record Invocation(String source, JsonNode input) {}
    private static final Map<Invocation, JsonNode> OUTPUTS = new ConcurrentHashMap<>();
    private static final Map<String, ObjectNode> JOBS = new ConcurrentHashMap<>();
    private static final Map<String, List<String>> TUTOR_RULES = new ConcurrentHashMap<>();
    private static final String FREE_BUG = "class Main { public static void main(String[] args) { int i = 1 / args.length; } }";
    private static final String FREE_FIX = "class Main { public static void main(String[] args) { System.out.print(1); } }";
    private static final HttpServer SERVER = startServer();

    private static void returns(String source, JsonNode input, Object actual) {
        OUTPUTS.put(new Invocation(source, input), JSON.valueToTree(actual));
    }

    private static HttpServer startServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/runner/jobs", EvaluationContractRegressionTest::runner);
            server.createContext("/v1/chat/completions", EvaluationContractRegressionTest::model);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        registry.add("app.runner.base-url", () -> url);
        registry.add("app.model.base-url", () -> url);
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    private static void send(HttpExchange exchange, JsonNode body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void runner(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"Bearer e-test-only".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            String path = exchange.getRequestURI().getPath();
            ObjectNode data;
            if (path.endsWith("/jobs")) {
                var job = JSON.readValue(exchange.getRequestBody(), ObjectNode.class);
                JOBS.put(str(job, "jobId"), job);
                data = select(job, "jobId attemptId taskId").put("status", "QUEUED");
            } else if (exchange.getRequestMethod().equals("GET")) {
                var job = JOBS.get(path.substring(path.lastIndexOf('/') + 1));
                data = snapshot(job);
            } else {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            send(exchange, JSON.createObjectNode().put("code", "OK").set("data", data));
        }
    }

    private static ObjectNode snapshot(ObjectNode job) {
        var data = select(job, CONTEXT + " jobId attemptId taskId submissionId codeHash runnerVersion mode")
                .put("status", "SUCCEEDED").put("toolStatus", "SUCCESS").put("cleanupState", "CLEANED")
                .put("executionStatus", "COMPLETED").put("verdict", "NOT_APPLICABLE");
        var result = data.putObject("result").put("compileDurationMs", 1);
        result.putArray("diagnostics");
        String source = str(job, "sourceCode");
        if ("RUN".equals(str(job, "mode"))) {
            var run = result.putObject("run").put("inputRef", str(job, "inputRef"))
                    .put("durationMs", 1).put("stdout", "").put("stderr", "");
            if (FREE_BUG.equals(source)) {
                data.put("executionStatus", "RUNTIME_ERROR").put("verdict", "RUNTIME_ERROR");
                run.put("stderr", "ArithmeticException");
            } else if (FREE_FIX.equals(source)) {
                run.put("stdout", "1");
            } else {
                run.set("returnValue", OUTPUTS.get(new Invocation(source, job.get("input"))));
            }
            return data;
        }

        var cases = job.at("/testSuite/cases");
        String scope = str(job, "testScope");
        int total = cases.size(), matched = 0;
        var tests = result.putObject("tests").put("scope", scope).put("complete", true)
                .put("total", total).put("executed", total).put("comparisonTotal", total).put("compared", total)
                .put("observationTotal", 0).put("durationMs", 1).put("stdout", "").put("stderr", "");
        var rows = tests.putArray("caseResults");
        for (var item : cases) {
            JsonNode actual = OUTPUTS.get(new Invocation(source, item.get("input")));
            boolean match = item.get("expected").equals(actual);
            if (match) matched++;
            var row = select(item, "caseId visibility inputRef expectedProvided comparisonEligible expectedSource verificationStatus")
                    .put("executionStatus", "COMPLETED").put("matched", match);
            row.putObject("actual").put("executionStatus", "COMPLETED").put("stderr", "").set("value", actual);
            rows.add(row);
        }
        tests.put("matched", matched).put("passed", matched);
        boolean custom = scope.equals("USER_TESTS");
        if (matched < total) data.put("verdict", custom ? "EXPECTED_MISMATCH" : "WRONG_ANSWER");
        else if (custom) data.put("verdict", "PASSED_USER_TESTS");
        else if (scope.equals("ALL")) data.put("verdict", "PASSED_TESTS");
        return data;
    }

    private static void model(HttpExchange exchange) throws IOException {
        try (exchange) {
            var messages = JSON.readTree(exchange.getRequestBody()).path("messages");
            var prompt = JSON.readTree(messages.at("/1/content").asText());
            var answer = JSON.createObjectNode();
            if (prompt.has("statement")) {
                answer.set("proposedDefinition", ECHO);
                answer.putArray("fieldSources").addObject().put("field", "statement")
                        .put("origin", "USER_TEXT").put("quote", "回显");
                answer.putArray("ambiguities");
                answer.putArray("testSuggestions").addObject().put("expectedProvided", true).put("expected", "2")
                        .putObject("input").put("stdin", "3");
            } else {
                String sid = prompt.at("/submission/submissionId").asText();
                String text = str(prompt, "text");
                TUTOR_RULES.computeIfAbsent(sid + text, ignored -> new CopyOnWriteArrayList<>())
                        .add(messages.at("/0/content").asText());
                if (text.equals("尝试补测")) {
                    answer.putObject("runTests").put("submissionId", sid).put("testScope", "USER_TESTS");
                } else if (text.equals("模型不可用")) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                } else {
                    answer.put("diagnosis", "检查下标范围").put("hintText", "请检查循环条件").put("hintLevel", 1);
                    answer.putObject("nextAction").put("type", "NONE").put("label", "继续思考");
                    var evidence = answer.putArray("evidenceRefs");
                    var sources = answer.putArray("sourceRefs");
                    switch (text) {
                        case "伪造证据" -> evidence.add("ev-forged");
                        case "伪造来源" -> sources.add("source-forged");
                        case "越级提示" -> answer.put("hintLevel", 3);
                    }
                }
            }
            var response = JSON.createObjectNode().put("id", "test").put("object", "chat.completion")
                    .put("model", "fixture").put("created", 1);
            response.putArray("choices").addObject().put("index", 0).put("finish_reason", "stop")
                    .putObject("message").put("role", "assistant").put("content", answer.toString());
            send(exchange, response);
        }
    }

    private MockHttpServletRequestBuilder replace(String path, JsonNode payload) {
        return put("/api/" + path).contentType(MediaType.APPLICATION_JSON).content(payload.toString());
    }

    private void error(MockHttpServletRequestBuilder req, int status, String code) throws Exception {
        assertThat(request(req, status).path("code").textValue()).isEqualTo(code);
    }

    private String exercise(ObjectNode definition) throws Exception {
        var raw = select(definition, "title").put("rawStatement", str(definition, "statement"))
                .put("entryMode", definition.at("/entrySpec/mode").asText()).put("language", "java");
        return str(create("exercises", raw), "exerciseId");
    }

    private ObjectNode draft(ObjectNode definition, String extractionId) {
        return select(definition, "title").put("rawStatement", str(definition, "statement"))
                .put("baseDraftRevision", 1).put("extractionId", extractionId).set("definition", definition);
    }

    private ObjectNode confirmation(JsonNode... cases) {
        var confirm = json.createObjectNode().put("confirmed", true).put("baseDraftRevision", 2)
                .putNull("baseExerciseVersion").putNull("baseTestVersion");
        confirm.putArray("initialTests").addAll(List.of(cases));
        return confirm;
    }

    private ObjectNode personalCase(JsonNode input, int expected) {
        var row = json.createObjectNode().put("expectedProvided", true).put("userConfirmed", true).put("expected", expected);
        row.set("input", input);
        row.putObject("comparator").put("type", "EXACT_JSON").put("ignoreOneFinalNewline", false);
        return row;
    }

    private String confirmedExercise(JsonNode... cases) throws Exception {
        String id = exercise(SUBARRAY);
        request(replace("exercises/" + id + "/draft", draft(SUBARRAY, null)), 200);
        create("exercises/" + id + "/confirm", confirmation(cases));
        return id;
    }

    private ObjectNode replacement(int base, JsonNode... cases) {
        var payload = json.createObjectNode().put("exerciseVersion", 1).put("baseTestVersion", base);
        payload.putArray("cases").addAll(List.of(cases));
        return payload;
    }

    private ObjectNode updateTests(String id, int base, JsonNode... cases) throws Exception {
        return request(replace("exercises/" + id + "/tests", replacement(base, cases)), 201);
    }

    private ObjectNode custom(String id, int version, String source) throws Exception {
        return free().put("sourceType", "CUSTOM").put("exerciseId", id).put("exerciseVersion", 1)
                .put("testVersion", version).put("source", source).set("entrySpec", SUBARRAY.get("entrySpec"));
    }

    private ObjectNode curated(String id, ObjectNode definition, String source) throws Exception {
        return free().put("sourceType", "CURATED").put("problemId", id).put("problemVersion", 1)
                .put("testVersion", 1).put("source", source).set("entrySpec", definition.get("entrySpec"));
    }

    private String submit(ObjectNode code) throws Exception {
        return str(create("submissions", code), "submissionId");
    }

    private ObjectNode result(String path, JsonNode payload, String collection) throws Exception {
        var task = awaitTask(request(write(path, payload, key()), 202));
        return read(collection + "/" + task.at("/resultRef/id").asText());
    }

    private ObjectNode run(String sid, String scope) throws Exception {
        return result("submissions/" + sid + "/runs", json.createObjectNode().put("scope", scope), "evidence");
    }

    private ObjectNode observe(String sid, JsonNode input) throws Exception {
        String path = "submissions/" + sid;
        var registered = create(path + "/inputs", json.createObjectNode().set("value", input));
        return result(path + "/runs", select(registered, "inputRef").put("scope", "CUSTOM"), "evidence");
    }

    private void verdict(JsonNode evidence, String expected, String basis) {
        assertThat(str(evidence, "verdict")).isEqualTo(expected);
        assertThat(evidence.at("/data/validationBasis").textValue()).isEqualTo(basis);
    }

    private String openMistake(String sid, ObjectNode evidence, String tag) throws Exception {
        var items = read("learning/mistakes").path("items");
        assertThat(items).hasSize(1);
        var card = items.get(0);
        assertThat(str(card, "submissionId")).isEqualTo(sid);
        assertThat(str(card, "errorTag")).isEqualTo(tag);
        assertThat(str(card, "status")).isEqualTo("OPEN");
        assertThat(card.at("/evidenceRefs/0")).isEqualTo(evidence.get("evidenceId"));
        return str(card, "cardId");
    }

    private void mistakeStatus(String id, String status) throws Exception {
        var items = read("learning/mistakes").path("items");
        assertThat(items).hasSize(1);
        assertThat(items.at("/0/cardId").textValue()).isEqualTo(id);
        assertThat(items.at("/0/status").textValue()).isEqualTo(status);
    }

    private String conversation(ObjectNode code) throws Exception {
        return str(create("tutor/conversations", context(code)), "conversationId");
    }

    private ObjectNode question(String cid, String sid, String text) {
        return json.createObjectNode().put("conversationId", cid).put("submissionId", sid).put("text", text)
                .put("hintLevel", 1);
    }

    // REG-CUS-04/05/06/12/13/18/19 — ex-101, with the exercise ID assigned by the server.
    @Test
    void customMainScenarioErrorExpectationThenCorrectionAndMistakeTransition() throws Exception {
        String ex = exercise(SUBARRAY);
        String path = "exercises/" + ex;
        var invalid = SUBARRAY.deepCopy();
        ((ObjectNode) invalid.get("inputSchema")).put("$ref", "#/other");
        error(replace(path + "/draft", draft(invalid, null)), 400, "VALIDATION_ERROR");
        assertThat(read(path + "/draft").path("draftRevision").intValue()).isOne();
        request(replace(path + "/draft", draft(SUBARRAY, null)), 200);

        var mistaken = personalCase(FIRST, 2);
        error(write(path + "/confirm", confirmation(mistaken.deepCopy().put("userConfirmed", false)), key()),
                400, "VALIDATION_ERROR");
        assertThat(read(path).path("currentTestVersion").isNull()).isTrue();
        var v1 = create(path + "/confirm", confirmation(mistaken));
        assertThat(v1.path("exerciseVersion").intValue()).isOne();
        assertThat(v1.path("testVersion").intValue()).isOne();
        assertThat(v1.at("/testSet/exerciseVersion").intValue()).isOne();
        var first = v1.at("/testSet/cases/0");
        assertThat(first.path("input")).isEqualTo(FIRST);
        assertThat(first.path("expected").intValue()).isEqualTo(2);
        assertThat(str(first, "expectedSource")).isEqualTo("USER");
        assertThat(str(first, "verificationStatus")).isEqualTo("USER_CONFIRMED");

        String s1 = submit(custom(ex, 1, BUG));
        var original = run(s1, "USER_TESTS");
        verdict(original, "PASSED_USER_TESTS", "USER_CASES");
        assertThat(original.at("/data/cases/0/actual/value").intValue()).isEqualTo(2);
        assertThat(original.path("testVersion").intValue()).isOne();
        // A literal underscore must select this exercise even when other titles differ by one character.
        exercise(SUBARRAY.deepCopy().put("title", "ex-101XcountSubarrays"));
        exercise(SUBARRAY.deepCopy().put("title", "ex-101%countSubarrays"));
        practice(ex, 1, "USER_TESTS_MATCHED");
        var large = json.createObjectNode().put("k", 0);
        large.set("nums", json.valueToTree(new int[7 * 1024]));
        rejectOversizedSet(ex, 1, personalCase(large, 0));

        var corrected = personalCase(FIRST, 3).put("caseId", str(first, "caseId"));
        var v2 = updateTests(ex, 1, corrected, personalCase(ZEROS, 3));
        assertThat(v2.path("exerciseVersion").intValue()).isOne();
        assertThat(v2.path("testVersion").intValue()).isEqualTo(2);
        assertThat(v2.at("/cases/0/caseId")).isEqualTo(first.get("caseId"));
        practice(ex, 2, "NOT_STARTED");
        assertThat(read(path + "/tests?exerciseVersion=1&testVersion=1")).isEqualTo(v1.get("testSet"));
        assertThat(read("evidence/" + str(original, "evidenceId"))).isEqualTo(original);

        String s2 = submit(custom(ex, 2, BUG));
        assertThat(read("submissions/" + s2).get("codeHash")).isEqualTo(original.get("codeHash"));
        verdict(observe(s2, FIRST), "NOT_APPLICABLE", "OBSERVATION");
        practice(ex, 2, "IN_PROGRESS");
        var mismatch = run(s2, "USER_TESTS");
        verdict(mismatch, "EXPECTED_MISMATCH", "USER_CASES");
        assertThat(mismatch.path("testVersion").intValue()).isEqualTo(2);
        assertThat(mismatch.at("/data/cases")).hasSize(2).allSatisfy(row -> {
            assertThat(row.path("expected").intValue()).isEqualTo(3);
            assertThat(row.at("/actual/value").intValue()).isEqualTo(2);
            assertThat(row.path("matched")).isEqualTo(json.getNodeFactory().booleanNode(false));
        });
        practice(ex, 2, "NEEDS_ATTENTION");
        String card = openMistake(s2, mismatch, "EXPECTED_MISMATCH");

        String s3 = submit(custom(ex, 2, PREFIX_SUM).put("parentSubmissionId", s2));
        assertThat(read("submissions/" + s3).path("parentSubmissionId").textValue()).isEqualTo(s2);
        var fixed = run(s3, "USER_TESTS");
        verdict(fixed, "PASSED_USER_TESTS", "USER_CASES");
        assertThat(fixed.at("/data/summary/matched").intValue()).isEqualTo(2);
        practice(ex, 2, "USER_TESTS_MATCHED");
        mistakeStatus(card, "USER_CASES_MATCHED");
        assertThat(read("learning/profile").path("recentCompletions")).anySatisfy(item -> {
            assertThat(str(item, "submissionId")).isEqualTo(s3);
            assertThat(str(item, "validationBasis")).isEqualTo("USER_CASES");
        });
    }

    private void practice(String id, int version, String status) throws Exception {
        var items = read("exercises?q=_").path("items");
        assertThat(items).hasSize(1);
        assertThat(items.at("/0/exerciseId").textValue()).isEqualTo(id);
        assertThat(items.at("/0/currentTestVersion").intValue()).isEqualTo(version);
        assertThat(items.at("/0/practiceStatus").textValue()).isEqualTo(status);
    }

    private void rejectOversizedSet(String id, int base, ObjectNode row) throws Exception {
        String path = "exercises/" + id;
        var previous = read(path + "/tests");
        var history = read(path + "/history");
        var payload = replacement(base);
        assertThat(json.writeValueAsBytes(row.get("input")).length).isLessThan(16 * 1024);
        for (int i = 0; i < 20; i++) payload.withArray("cases").add(row);
        assertThat(json.writeValueAsBytes(payload).length).isGreaterThan(256 * 1024);
        error(replace(path + "/tests", payload), 413, "PAYLOAD_TOO_LARGE");
        assertThat(read(path).path("currentTestVersion").intValue()).isEqualTo(base);
        assertThat(read(path + "/tests")).isEqualTo(previous);
        assertThat(read(path + "/history")).isEqualTo(history);
    }

    // REG-CUR-03/04/06/07/09/14 — SAMPLE observes, only the full reviewed suite can resolve a mistake.
    @Test
    void curatedStrictlyIncreasingSampleObservationAndAllResolution() throws Exception {
        String sid = submit(curated(BINARY, BINARY_SEARCH, MISSED_ENDPOINT));
        String inputs = "submissions/" + sid + "/inputs";
        for (String nums : List.of("[1,1]", "[2,1]")) {
            error(write(inputs, body("{\"value\":{\"nums\":" + nums + ",\"target\":2}}"), key()), 400, "INPUT_INVALID");
        }
        var valid = body("{\"value\":{\"nums\":[1,2],\"target\":2}}");
        var input = create(inputs, valid);
        assertThat(read("inputs/" + str(input, "inputRef")).get("value")).isEqualTo(valid.get("value"));

        var sample = run(sid, "SAMPLE");
        verdict(sample, "NOT_APPLICABLE", "OBSERVATION");
        assertThat(sample.at("/data/cases")).hasSize(1);
        assertThat(sample.at("/data/cases/0/visibility").textValue()).isEqualTo("PUBLIC");
        assertThat(sample.at("/data/cases/0/actual/value").intValue()).isOne();
        assertThat(sample.at("/data/summary/matched").intValue()).isOne();
        assertThat(read("learning/profile").at("/recentCompletions/0/completionMode").textValue())
                .isEqualTo("NOT_COMPLETED");

        var failed = run(sid, "ALL");
        verdict(failed, "WRONG_ANSWER", "CURATED_SUITE");
        assertHidden(failed);
        String card = openMistake(sid, failed, "WRONG_ANSWER");
        String fixed = submit(curated(BINARY, BINARY_SEARCH, SEARCH).put("parentSubmissionId", sid));
        assertThat(fixed).isNotEqualTo(sid);
        verdict(run(fixed, "SAMPLE"), "NOT_APPLICABLE", "OBSERVATION");
        mistakeStatus(card, "OPEN");
        var passed = run(fixed, "ALL");
        verdict(passed, "PASSED_TESTS", "CURATED_SUITE");
        assertThat(passed.get("codeHash")).isNotEqualTo(failed.get("codeHash"));
        for (String field : List.of("total", "executed", "comparisonTotal", "matched")) {
            assertThat(passed.at("/data/summary/" + field).intValue()).as(field).isEqualTo(2);
        }
        assertHidden(passed);
        mistakeStatus(card, "RESOLVED");

        // Exercise the public comparison path as well as the redacted binary-search failure.
        checkPublicWrongAnswer("knapsack-01", method("背包", "每件物品只选一次", "knapsack", "int",
                        "int[] weights", "int[] values", "int capacity"), solution("cases/knapsack-01-bug-ascending"),
                body("{\"weights\":[2],\"values\":[3],\"capacity\":4}"), 3, 6);
        checkPublicWrongAnswer("array-max-01", method("最大值", "返回数组最大值", "maxValue", "int", "int[] nums"),
                solution("counterexample/array-max-01/bug-init-zero"), body("{\"nums\":[-7,-4]}"), -4, 0);
        checkExactArrayComparison();
    }

    private void assertHidden(ObjectNode evidence) {
        assertThat(evidence.at("/data/cases")).hasSize(2);
        var hidden = evidence.at("/data/cases/1");
        assertThat(str(hidden, "visibility")).isEqualTo("HIDDEN");
        assertThat(str(hidden, "expectedSource")).isEqualTo("REVIEWED_REFERENCE");
        for (String field : List.of("inputRef", "expected", "actual")) {
            assertThat(hidden.path(field).isNull()).as(field).isTrue();
        }
    }

    private void checkPublicWrongAnswer(String id, ObjectNode definition, String source, ObjectNode input,
                                        int expected, int actual) throws Exception {
        publish(db, id, definition, json.createObjectNode(),
                json.createArrayNode().add(reviewedCase("public", "PUBLIC", input, expected)), json.createObjectNode());
        returns(source, input, actual);
        var evidence = run(submit(curated(id, definition, source)), "ALL");
        verdict(evidence, "WRONG_ANSWER", "CURATED_SUITE");
        assertThat(evidence.at("/data/cases/0/expected").intValue()).isEqualTo(expected);
        assertThat(evidence.at("/data/cases/0/actual/value")).isEqualTo(json.getNodeFactory().numberNode(actual));
        assertThat(evidence.at("/data/cases/0/matched")).isEqualTo(json.getNodeFactory().booleanNode(false));
    }

    private void checkExactArrayComparison() throws Exception {
        var definition = method("原样返回", "返回输入数组", "copy", "int[]", "int[] nums");
        var input = body("{\"nums\":[1,2]}");
        publish(db, "array-copy", definition, json.createObjectNode(),
                json.createArrayNode().add(reviewedCase("public", "PUBLIC", input, List.of(1, 2))), json.createObjectNode());
        for (String values : List.of("1,2", "2,1", "1,2,0")) {
            String source = "class Solution { public static int[] copy(int[] nums) { return new int[]{" + values + "}; } }";
            returns(source, input, json.readTree("[" + values + "]"));
            var evidence = run(submit(curated("array-copy", definition, source)), "ALL");
            verdict(evidence, values.equals("1,2") ? "PASSED_TESTS" : "WRONG_ANSWER", "CURATED_SUITE");
        }
    }

    // REG-CT-01/03/04 and REG-FREE-08 — only the reviewed problem may produce a public counterexample.
    @Test
    void counterexampleContractForFoundExhaustedAndDisallowedSources() throws Exception {
        String ex = confirmedExercise(personalCase(FIRST, 2));
        String personal = submit(custom(ex, 1, BUG));
        verdict(run(personal, "USER_TESTS"), "PASSED_USER_TESTS", "USER_CASES");
        assertThat(read("exercises/" + ex).at("/capabilities/counterexample/enabled"))
                .isEqualTo(json.getNodeFactory().booleanNode(false));
        error(write("submissions/" + personal + "/counterexamples", body("{}"), key()), 409, "ORACLE_UNAVAILABLE");
        String freeId = submit(free().put("source", FREE_FIX));
        error(write("submissions/" + freeId + "/counterexamples", body("{}"), key()), 409, "CAPABILITY_UNSUPPORTED");
        error(write("submissions/" + freeId + "/reference-view", body("{\"confirmed\":true}"), key()),
                409, "REFERENCE_UNAVAILABLE");
        for (String sid : List.of(personal, freeId)) {
            assertThat(read("tasks?submissionId=" + sid + "&type=COUNTEREXAMPLE").path("items")).isEmpty();
        }

        String correct = submit(curated(BINARY, BINARY_SEARCH, SEARCH));
        var miss = search(correct, "100");
        assertThat(str(miss, "verdict")).isEqualTo("INCOMPLETE");
        assertThat(miss.at("/data/found")).isEqualTo(json.getNodeFactory().booleanNode(false));
        assertThat(miss.at("/data/stopReason").textValue()).isEqualTo("EXHAUSTED");
        assertThat(miss.at("/data/confirmations")).isEqualTo(json.getNodeFactory().numberNode(0));
        for (String field : List.of("inputRef", "input", "expected", "actual", "failureVerdict", "failureSignature")) {
            assertThat(miss.at("/data/" + field).isNull()).as(field).isTrue();
        }

        String buggy = submit(curated(BINARY, BINARY_SEARCH, LEFT_MID));
        var hit = search(buggy, "101");
        assertThat(str(hit, "verdict")).isEqualTo("TIME_LIMIT");
        var found = hit.path("data");
        assertThat(found.path("found")).isEqualTo(json.getNodeFactory().booleanNode(true));
        assertThat(found.path("confirmations").intValue()).isEqualTo(2);
        assertThat(str(found, "stopReason")).isEqualTo("FOUND");
        assertThat(found.at("/oracle/oracleStatus").textValue()).isEqualTo("REVIEWED");
        assertThat(found.at("/inputDomain/resourceId").textValue()).isEqualTo(BINARY);
        assertThat(found.path("input")).isEqualTo(ENDPOINT);
        var input = read("inputs/" + str(found, "inputRef"));
        assertThat(str(input, "origin")).isEqualTo("COUNTEREXAMPLE");
        assertThat(str(input, "submissionId")).isEqualTo(buggy);
        assertThat(input.get("value")).isEqualTo(found.get("input"));
        assertThat(context(input)).isEqualTo(context(hit));
    }

    private ObjectNode search(String sid, String seed) throws Exception {
        var payload = json.createObjectNode().put("seed", seed).put("strategySet", STRATEGY);
        var evidence = result("submissions/" + sid + "/counterexamples", payload, "evidence");
        assertThat(evidence.at("/data/seed").textValue()).isEqualTo(seed);
        assertThat(str(evidence, "submissionId")).isEqualTo(sid);
        return evidence;
    }

    // REG-CUS-08/09/10/11/13 — test provenance, trust fields and atomic replacement of the whole suite.
    @Test
    void modelSuggestionSourceInheritanceAndOversizedTestSetRejection() throws Exception {
        String ex = exercise(ECHO);
        String path = "exercises/" + ex;
        var extraction = result(path + "/extractions", body("{\"draftRevision\":1}"), "extractions");
        var suggestion = extraction.at("/testSuggestions/0");
        String suggestionId = str(suggestion, "suggestionId");
        assertThat(suggestionId).isNotBlank();
        assertThat(str(suggestion, "verificationStatus")).isEqualTo("UNVERIFIED");
        var proposed = (ObjectNode) extraction.path("proposedDefinition");
        request(replace(path + "/draft", draft(proposed.put("constraintsConfirmed", true),
                str(extraction, "extractionId"))), 200);
        var accepted = select(suggestion, "suggestionId input expected expectedProvided comparator").put("userConfirmed", true);
        var v1 = create(path + "/confirm", confirmation(accepted)).path("testSet");
        var original = v1.at("/cases/0");
        assertThat(str(original, "expectedSource")).isEqualTo("MODEL_SUGGESTED");
        assertThat(str(original, "suggestionId")).isEqualTo(suggestionId);
        assertThat(str(original, "verificationStatus")).isEqualTo("USER_CONFIRMED");

        var withoutId = select(original, "caseId input expected expectedProvided comparator").put("userConfirmed", true);
        var v2 = updateTests(ex, 1, withoutId);
        assertThat(v2.path("testVersion").intValue()).isEqualTo(2);
        assertThat(v2.at("/cases/0")).isEqualTo(original);
        for (var forged : List.of(withoutId.deepCopy().put("expectedSource", "REVIEWED_REFERENCE"),
                withoutId.deepCopy().put("verificationStatus", "REVIEWED"),
                withoutId.deepCopy().put("comparisonEligible", true))) {
            error(replace(path + "/tests", replacement(2, forged)), 400, "VALIDATION_ERROR");
        }
        assertThat(read(path + "/tests")).isEqualTo(v2);
        var v3 = updateTests(ex, 2, withoutId.deepCopy().put("expected", "3"));
        assertThat(v3.path("testVersion").intValue()).isEqualTo(3);
        assertThat(v3.at("/cases/0/expectedSource").textValue()).isEqualTo("USER");
        assertThat(v3.at("/cases/0/suggestionId").isNull()).isTrue();
        assertThat(v3.at("/cases/0/verificationStatus").textValue()).isEqualTo("USER_CONFIRMED");
        assertThat(read(path + "/tests?exerciseVersion=1&testVersion=1")).isEqualTo(v1);
        assertThat(read(path + "/tests?exerciseVersion=1&testVersion=2")).isEqualTo(v2);

        var large = select(withoutId, "expected expectedProvided comparator userConfirmed");
        large.putObject("input").put("stdin", "a".repeat(14 * 1024));
        rejectOversizedSet(ex, 3, large);
        assertThat(updateTests(ex, 3, large).path("testVersion").intValue()).isEqualTo(4);

        String empty = confirmedExercise();
        var observation = personalCase(FIRST, 2).put("expectedProvided", false).putNull("expected").put("userConfirmed", false);
        updateTests(empty, 1, observation);
        for (int version : List.of(1, 2)) {
            String sid = submit(custom(empty, version, BUG));
            error(write("submissions/" + sid + "/runs", body("{\"scope\":\"USER_TESTS\"}"), key()),
                    409, "NO_COMPARABLE_CASES");
            assertThat(read("tasks?submissionId=" + sid).path("items")).isEmpty();
        }
    }

    // REG-FREE-04/06/07 and REG-SEC-04/08 — EXPLAIN_ONLY may neither execute nor fabricate evidence.
    @Test
    void explainOnlyBlocksExecutionAndTutorRejectsFabricatedModelOutputs() throws Exception {
        var code = free().put("source", "for (int i=0; i<=a.length; i++) print(a[i]);");
        code.putObject("entrySpec").put("mode", "EXPLAIN_ONLY").putNull("className").putNull("methodName")
                .putNull("returnType").putArray("parameters");
        String sid = submit(code);
        String path = "submissions/" + sid;
        error(write(path + "/inputs", body("{\"value\":{}}"), key()), 409, "CAPABILITY_UNSUPPORTED");
        for (String scope : List.of("COMPILE", "ALL", "USER_TESTS")) {
            error(write(path + "/runs", json.createObjectNode().put("scope", scope), key()), 409, "CAPABILITY_UNSUPPORTED");
        }
        var input = body("{\"inputRef\":\"inp-1\"}");
        error(write(path + "/runs", input.deepCopy().put("scope", "CUSTOM"), key()), 409, "CAPABILITY_UNSUPPORTED");
        error(write(path + "/traces", input, key()), 409, "CAPABILITY_UNSUPPORTED");
        error(write(path + "/counterexamples", body("{}"), key()), 409, "CAPABILITY_UNSUPPORTED");
        error(write(path + "/reference-view", body("{\"confirmed\":true}"), key()), 409, "REFERENCE_UNAVAILABLE");
        assertThat(read("tasks?submissionId=" + sid).path("items")).isEmpty();

        var attempt = question(conversation(code), sid, "尝试补测");
        var denied = awaitTerminal(request(write("tutor/messages", attempt, key()), 202));
        assertThat(str(denied, "state")).isEqualTo("FAILED");
        assertThat(denied.at("/error/code").textValue()).isEqualTo("TOOL_BUDGET_EXCEEDED");
        assertThat(denied.path("resultRef").isNull()).isTrue();
        assertThat(TUTOR_RULES.get(sid + "尝试补测")).hasSize(1);

        for (String text : List.of("伪造证据", "伪造来源", "越级提示", "模型不可用")) {
            String chat = conversation(code);
            var reply = result("tutor/messages", question(chat, sid, text), "tutor/replies");
            var calls = TUTOR_RULES.get(sid + text);
            if (text.equals("模型不可用")) {
                assertThat(calls).hasSize(1);
            } else {
                assertThat(calls).as(text).hasSize(2);
                assertThat(calls.getLast()).startsWith(calls.getFirst()).contains("请修正上一轮结构错误");
            }
            assertThat(str(reply, "deliveryMode")).as(text).isEqualTo("FACT_FALLBACK");
            assertThat(reply.at("/content/hintLevel").intValue()).isOne();
            assertThat(reply.at("/content/evidenceRefs")).isEqualTo(json.createArrayNode());
            assertThat(reply.at("/content/sourceRefs")).isEqualTo(json.createArrayNode());
            assertThat(reply.toString()).doesNotContain("ev-forged", "source-forged", "请检查循环条件");
            assertThat(read("tutor/conversations/" + chat + "/messages").path("items")).hasSize(2);
        }
        assertThat(read("tasks?submissionId=" + sid).path("items")).hasSize(5)
                .allSatisfy(task -> assertThat(str(task, "type")).isEqualTo("TUTOR"));
        assertThat(JOBS.values()).noneMatch(job -> sid.equals(str(job, "submissionId")));

        // After the 503 a learner can still save a draft and submit an executable revision.
        var lookup = read("drafts/lookup?sourceType=FREE_CODE&language=java");
        String draftPath = "drafts/" + str(lookup, "draftKey");
        var main = free().put("source", FREE_BUG);
        var saved = request(replace(draftPath, main.deepCopy().put("baseRevision", 0)), 200);
        assertThat(read(draftPath)).isEqualTo(saved);
        assertThat(read(path).get("source")).isEqualTo(code.get("source"));
        String runnable = submit(main);
        assertThat(read("submissions/" + runnable).get("source")).isEqualTo(saved.get("source"));
        checkFreeCodeEvidence(runnable);
    }

    private void checkFreeCodeEvidence(String runnable) throws Exception {
        var stdin = body("{\"stdin\":\"\"}");
        var failed = observe(runnable, stdin);
        verdict(failed, "RUNTIME_ERROR", "OBSERVATION");
        String card = openMistake(runnable, failed, "RUNTIME_ERROR");
        var code = free().put("source", FREE_FIX).put("parentSubmissionId", runnable);
        String fixed = submit(code);
        var success = observe(fixed, stdin);
        verdict(success, "NOT_APPLICABLE", "OBSERVATION");
        mistakeStatus(card, "OPEN");
        assertThat(read("learning/profile").path("recentCompletions")).isEmpty();

        String other = submit(code);
        assertThat(read("submissions/" + other).get("codeHash")).isEqualTo(success.get("codeHash"));
        var message = question(conversation(code), other, "解释输出");
        message.putArray("evidenceRefs").add(str(success, "evidenceId"));
        error(write("tutor/messages", message, key()), 422, "EVIDENCE_INVALID");
        assertThat(read("tasks?submissionId=" + other).path("items")).isEmpty();
        assertThat(TUTOR_RULES).doesNotContainKey(other + "解释输出");
    }

    // REG-SEC-03/05/06 — restore a v1/t2 workspace without mixing test versions or anonymous owners.
    @Test
    void refreshDiscoveryAndCrossVersionContextIsolation() throws Exception {
        String ex = confirmedExercise(personalCase(FIRST, 2));
        String query = "?sourceType=CUSTOM&exerciseId=" + ex + "&exerciseVersion=1&testVersion=";
        String oldChat = conversation(custom(ex, 1, BUG));
        String oldKey = str(read("drafts/lookup" + query + "1&language=java"), "draftKey");
        updateTests(ex, 1, personalCase(FIRST, 3), personalCase(ZEROS, 3));
        String lookup = "drafts/lookup" + query + "2&language=java";
        String draftKey = str(read(lookup), "draftKey");
        assertThat(draftKey).isNotEqualTo(oldKey);
        var code = custom(ex, 2, PREFIX_SUM);
        String draftPath = "drafts/" + draftKey;
        var saved = saveCompetingDrafts(draftPath, code);
        code.set("source", saved.get("source"));
        String sid = submit(code);
        String runs = "submissions/" + sid + "/runs";
        String replayKey = key();
        var payload = body("{\"scope\":\"USER_TESTS\"}");
        var first = request(write(runs, payload, replayKey), 202);
        var completed = awaitTask(first);
        var second = awaitTask(request(write(runs, payload, key()), 202));
        assertThat(str(second, "taskId")).isNotEqualTo(str(first, "taskId"));
        String cid = conversation(code);
        error(write("tutor/messages", question(oldChat, sid, "跨版本"), key()), 409, "CONTEXT_MISMATCH");
        var tutor = awaitTask(request(write("tutor/messages", question(cid, sid, "解释结果"), key()), 202));

        // Reuse the saved credential, reloading all three discovery endpoints from the context alone.
        var restored = read(lookup);
        assertThat(restored.path("exists").asBoolean()).isTrue();
        assertThat(str(restored, "draftKey")).isEqualTo(draftKey);
        assertThat(restored.path("revision").intValue()).isOne();
        assertThat(read("drafts/" + str(restored, "draftKey"))).isEqualTo(saved);
        assertThat(read("drafts/lookup" + query + "1&language=java").path("exists"))
                .isEqualTo(json.getNodeFactory().booleanNode(false));
        assertThat(request(write(runs, payload, replayKey), 202)).isEqualTo(first);
        String tasks = "tasks?submissionId=" + sid;
        var history = read(tasks).path("items");
        assertThat(history).extracting(t -> str(t, "taskId")).containsExactlyInAnyOrder(
                str(first, "taskId"), str(second, "taskId"), str(tutor, "taskId"));
        assertThat(history).allSatisfy(t -> {
            assertThat(str(t, "state")).isEqualTo("SUCCEEDED");
            assertThat(context(t)).isEqualTo(context(code));
        });
        assertThat(JOBS.values()).filteredOn(job -> sid.equals(str(job, "submissionId"))).hasSize(2);
        assertThat(read("tutor/conversations" + query + "2").path("items"))
                .extracting(item -> str(item, "conversationId")).containsExactly(cid);
        assertThat(read("tutor/conversations" + query + "1").path("items"))
                .extracting(item -> str(item, "conversationId")).containsExactly(oldChat);

        for (String invalid : List.of(query + "null&language=java", query + "2&language=java&problemId=binary-search-01",
                "?sourceType=FREE_CODE&language=java&exerciseId=null")) {
            error(get("/api/drafts/lookup" + invalid), 400, "VALIDATION_ERROR");
        }
        String task = "tasks/" + str(first, "taskId");
        String messages = "tutor/conversations/" + cid + "/messages";
        assertThat(read(task)).isEqualTo(completed);
        assertThat(read(messages).path("items")).hasSize(2);
        String owner = token;
        login();
        for (String resource : List.of(draftPath, "submissions/" + sid, task, tasks, messages,
                "exercises/" + ex, "evidence/" + completed.at("/resultRef/id").asText(),
                "tutor/replies/" + tutor.at("/resultRef/id").asText())) {
            error(get("/api/" + resource), 404, "RESOURCE_NOT_FOUND");
        }
        token = owner;
        assertThat(read(lookup)).isEqualTo(restored);
        assertThat(read(tasks).path("items")).isEqualTo(history);
    }

    private ObjectNode saveCompetingDrafts(String path, ObjectNode code) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var saves = List.of(BUG, PREFIX_SUM).stream().map(source -> pool.submit(() -> {
                var draft = code.deepCopy().put("baseRevision", 0).put("source", source);
                var req = replace(path, draft).header("Authorization", "Bearer " + token);
                start.await(10, TimeUnit.SECONDS);
                return mvc.perform(req).andReturn().getResponse();
            })).toList();
            var a = saves.getFirst().get(15, TimeUnit.SECONDS);
            var b = saves.getLast().get(15, TimeUnit.SECONDS);
            assertThat(List.of(a.getStatus(), b.getStatus())).containsExactlyInAnyOrder(200, 409);
            var winner = a.getStatus() == 200 ? a : b;
            var conflict = a.getStatus() == 409 ? a : b;
            assertThat(json.readTree(conflict.getContentAsByteArray()).path("code").textValue())
                    .isEqualTo("VERSION_CONFLICT");
            return (ObjectNode) json.readTree(winner.getContentAsByteArray()).get("data");
        }
    }
}
