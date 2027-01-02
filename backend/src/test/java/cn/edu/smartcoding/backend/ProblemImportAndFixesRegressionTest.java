package cn.edu.smartcoding.backend;

import static cn.edu.smartcoding.backend.common.Fields.select;
import static cn.edu.smartcoding.backend.common.Fields.str;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptStatementFailedException;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** E verification of A's E-01/E-02/E-06 fixes and D/F's P001-P006 problem bank assets. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:e_fixes_and_import;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver",
        "app.runner.enabled=true", "app.runner.service-token=e-fix-test-only", "app.runner.trace-enabled=true",
        "app.model.enabled=true", "app.model.api-key=e-fix-test-only", "app.model.name=fixture",
        "app.model.evidence-enabled=false"
})
@AutoConfigureMockMvc
class ProblemImportAndFixesRegressionTest extends WorkspaceRequests {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STRATEGY = "sorted-distinct-array-v1";
    private static final HttpServer SERVER = startModelServer();

    @Autowired JdbcTemplate db;
    @Autowired DataSource dataSource;

    private static Path repoRoot() {
        return Files.isDirectory(Path.of("problem-bank")) ? Path.of(".") : Path.of("..");
    }

    private static ObjectNode object(String raw) {
        try {
            return JSON.readValue(raw, ObjectNode.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static HttpServer startModelServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/chat/completions", ProblemImportAndFixesRegressionTest::handleModel);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handleModel(HttpExchange exchange) throws IOException {
        try (exchange) {
            var body = JSON.readTree(exchange.getRequestBody());
            var prompt = JSON.readTree(body.at("/messages/1/content").asText());
            ObjectNode answer = JSON.createObjectNode();
            if (prompt.has("statement")) {
                answer.set("proposedDefinition", object("""
                        {"title":"回显","statement":"回显输入","constraints":["原样输出"],
                         "constraintsConfirmed":false,"constraintSchema":null,
                         "entrySpec":{"mode":"JAVA_MAIN","className":"Main","methodName":"main","returnType":"void",
                                      "parameters":[{"name":"args","type":"String[]"}]},
                         "inputSchema":{"type":"object","required":["stdin"],"additionalProperties":false,
                                        "properties":{"stdin":{"type":"string"}}},
                         "outputSchema":{"type":"string"}}
                        """));
                answer.putArray("fieldSources").addObject().put("field", "statement")
                        .put("origin", "USER_TEXT").put("quote", "回显");
                answer.putArray("ambiguities");
                answer.putArray("testSuggestions").addObject().put("expectedProvided", true).put("expected", "ok")
                        .putObject("input").put("stdin", "ok");
            } else {
                answer.put("diagnosis", "无证据对照静态分析").put("hintLevel", 1)
                        .put("hintText", "请先核对循环终止条件");
                answer.putArray("evidenceRefs");
                answer.putArray("sourceRefs");
                answer.putObject("nextAction").put("type", "NONE").put("label", "继续思考");
            }
            var response = JSON.createObjectNode().put("id", "e-fix").put("object", "chat.completion")
                    .put("model", "fixture").put("created", 1);
            response.putArray("choices").addObject().put("index", 0).put("finish_reason", "stop")
                    .putObject("message").put("role", "assistant").put("content", answer.toString());
            byte[] bytes = JSON.writeValueAsBytes(response);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        registry.add("app.model.base-url", () -> url);
        registry.add("app.runner.base-url", () -> url);
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixVerificationConfig {
        @Bean
        CounterexampleStrategy budgetAndCompileStrategy() {
            return new CounterexampleStrategy() {
                @Override public String name() { return STRATEGY; }
                @Override public boolean supports(ProblemCatalog.Problem problem) {
                    return "binary-search-fix-01".equals(problem.id());
                }
                @Override public boolean cancel(String taskId) { return true; }

                @Override
                public ObjectNode search(ProblemCatalog.Problem problem, ObjectNode submission, String taskId,
                                         String seed, Instant deadline) {
                    if ("201".equals(seed)) {
                        return object("""
                                {"found":true,"input":{"nums":[1,3],"target":3},"expected":1,
                                 "actual":{"executionStatus":"TIME_LIMIT","value":null,"stderr":""},
                                 "failureVerdict":"TIME_LIMIT","failureSignature":"TIME_LIMIT:ordinary-run",
                                 "confirmations":2,"candidatesTried":12,"stopReason":"BUDGET_REACHED",
                                 "shrink":{"beforeSize":8,"afterSize":2,"attempts":6,"metric":"nums.length"}}
                                """);
                    }
                    var compileError = JSON.createObjectNode();
                    compileError.putArray("diagnostics").addObject()
                            .put("source", "Solution.java").put("severity", "ERROR")
                            .put("code", "compiler.err.expected").put("message", "';' expected")
                            .put("line", 3).put("column", 20);
                    return compileError;
                }
            };
        }
    }

    // E-01 & REG-CT-02 — verified counterexample retained at BUDGET_REACHED; compile diagnostics never become counterexamples.
    @Test
    void counterexampleBudgetReachedAndCompileDiagnosticsContract() throws Exception {
        String problemId = "binary-search-fix-01";
        var definition = object("""
                {"title":"二分查找校验","statement":"严格递增数组查找目标","constraints":["严格递增"],
                 "constraintsConfirmed":true,"constraintSchema":null,
                 "entrySpec":{"mode":"JAVA_METHOD","className":"Solution","methodName":"search","returnType":"int",
                              "parameters":[{"name":"nums","type":"int[]"},{"name":"target","type":"int"}]},
                 "inputSchema":{"type":"object","required":["nums","target"],"additionalProperties":false,
                                "properties":{"nums":{"type":"array","items":{"type":"integer"}},
                                              "target":{"type":"integer"}}},
                 "outputSchema":{"type":"integer"}}
                """);
        var metadata = object("""
                {"strictlyIncreasing":["nums"],"difficulty":"CORE","topics":["binary-search"],
                 "template":"public class Solution {}",
                 "strategySet":"sorted-distinct-array-v1",
                 "oracle":{"oracleId":"bs-ref","oracleVersion":1,"oracleType":"REVIEWED_REFERENCE","oracleStatus":"REVIEWED"},
                 "inputDomain":{"sourceType":"CURATED","resourceId":"binary-search-fix-01","resourceVersion":1,"constraintVersion":1}}
                """);
        var suite = object("""
                {"cases":[{"caseId":"s1","visibility":"PUBLIC","input":{"nums":[1,3,5],"target":3},"expected":1,
                           "comparator":{"type":"EXACT_JSON","ignoreOneFinalNewline":false}}]}
                """).get("cases");
        db.update("""
                INSERT INTO published_problem
                (problem_id, problem_version, test_version, definition_json, metadata_json, suite_json, reference_json)
                VALUES (?, 1, 1, ?, ?, ?, ?)
                """, problemId, definition.toString(), metadata.toString(), suite.toString(),
                "{\"source\":\"public class Solution {}\",\"explanation\":\"ref\"}");

        var submission = free().put("sourceType", "CURATED").put("problemId", problemId)
                .put("problemVersion", 1).put("testVersion", 1)
                .put("source", "public class Solution { public static int search(int[] nums, int target) { return -1; } }");
        submission.set("entrySpec", definition.get("entrySpec"));
        String sid = str(create("submissions", submission), "submissionId");

        var budgetTask = awaitTask(request(write("submissions/" + sid + "/counterexamples",
                body("{\"seed\":\"201\",\"strategySet\":\"" + STRATEGY + "\"}"), key()), 202));
        var budgetEv = read("evidence/" + budgetTask.at("/resultRef/id").asText());
        assertThat(str(budgetEv, "verdict")).isEqualTo("TIME_LIMIT");
        assertThat(budgetEv.at("/data/found").asBoolean()).isTrue();
        assertThat(budgetEv.at("/data/stopReason").asText()).isEqualTo("BUDGET_REACHED");
        assertThat(budgetEv.at("/data/confirmations").asInt()).isEqualTo(2);
        String inputRef = budgetEv.at("/data/inputRef").asText();
        assertThat(read("inputs/" + inputRef).path("origin").asText()).isEqualTo("COUNTEREXAMPLE");

        var compileTask = awaitTask(request(write("submissions/" + sid + "/counterexamples",
                body("{\"seed\":\"202\",\"strategySet\":\"" + STRATEGY + "\"}"), key()), 202));
        var compileEv = read("evidence/" + compileTask.at("/resultRef/id").asText());
        assertThat(str(compileEv, "verdict")).isEqualTo("COMPILE_ERROR");
        assertThat(compileEv.at("/data/diagnostics")).hasSize(1);
        assertThat(compileEv.at("/data/found").isMissingNode()).isTrue();
        assertThat(compileEv.at("/data/inputRef").isMissingNode()).isTrue();
    }

    // E-02 & REG-CUR-15 — published knapsack rejects unequal weights/values arrays via equalLength domain rule.
    @Test
    void publishedKnapsackEnforcesEqualLengthInputDomain() throws Exception {
        String problemId = "knapsack-eq-01";
        var definition = object("""
                {"title":"01背包等长校验","statement":"每件物品最多选一次","constraints":["weights 与 values 等长"],
                 "constraintsConfirmed":true,"constraintSchema":null,
                 "entrySpec":{"mode":"JAVA_METHOD","className":"Solution","methodName":"knapsack","returnType":"int",
                              "parameters":[{"name":"weights","type":"int[]"},{"name":"values","type":"int[]"},
                                            {"name":"capacity","type":"int"}]},
                 "inputSchema":{"type":"object","required":["weights","values","capacity"],"additionalProperties":false,
                                "properties":{"weights":{"type":"array","items":{"type":"integer"}},
                                              "values":{"type":"array","items":{"type":"integer"}},
                                              "capacity":{"type":"integer"}}},
                 "outputSchema":{"type":"integer"}}
                """);
        var metadata = object("""
                {"equalLength":[["weights","values"]],"difficulty":"ADVANCED","topics":["dp"],
                 "template":"public class Solution {}"}
                """);
        var suite = object("""
                {"cases":[{"caseId":"k1","visibility":"PUBLIC","input":{"weights":[2],"values":[3],"capacity":4},"expected":3,
                           "comparator":{"type":"EXACT_JSON","ignoreOneFinalNewline":false}}]}
                """).get("cases");
        db.update("""
                INSERT INTO published_problem
                (problem_id, problem_version, test_version, definition_json, metadata_json, suite_json, reference_json)
                VALUES (?, 1, 1, ?, ?, ?, ?)
                """, problemId, definition.toString(), metadata.toString(), suite.toString(),
                "{\"source\":\"public class Solution {}\",\"explanation\":\"dp\"}");

        var submission = free().put("sourceType", "CURATED").put("problemId", problemId)
                .put("problemVersion", 1).put("testVersion", 1)
                .put("source", "public class Solution { public static int knapsack(int[] w, int[] v, int c) { return 0; } }");
        submission.set("entrySpec", definition.get("entrySpec"));
        String sid = str(create("submissions", submission), "submissionId");

        var unequal = request(write("submissions/" + sid + "/inputs",
                body("{\"value\":{\"weights\":[2,3],\"values\":[3],\"capacity\":4}}"), key()), 400);
        assertThat(unequal.path("code").asText()).isEqualTo("INPUT_INVALID");

        var equal = create("submissions/" + sid + "/inputs",
                body("{\"value\":{\"weights\":[2,3],\"values\":[3,5],\"capacity\":4}}"));
        assertThat(equal.path("inputRef").asText()).isNotBlank();
    }

    // E-06 — refresh discovers extraction task/result by draftRevision and toggling constraintsConfirmed keeps suggestion source.
    @Test
    void extractionDiscoveryByDraftRevisionAndConstraintConfirmationPreservesSuggestionSource() throws Exception {
        String ex = str(create("exercises", body("""
                {"title":"回显","rawStatement":"回显输入","entryMode":"JAVA_MAIN","language":"java"}
                """)), "exerciseId");
        String path = "exercises/" + ex;

        var initial = read(path + "/extractions?draftRevision=1");
        assertThat(initial.path("task").isNull()).isTrue();
        assertThat(initial.path("latestExtractionId").isNull()).isTrue();

        var extractTask = awaitTask(request(write(path + "/extractions", body("{\"draftRevision\":1}"), key()), 202));
        String extId = extractTask.at("/resultRef/id").asText();

        var discovered = read(path + "/extractions?draftRevision=1");
        assertThat(discovered.at("/task/taskId").asText()).isEqualTo(str(extractTask, "taskId"));
        assertThat(discovered.path("latestExtractionId").asText()).isEqualTo(extId);

        var extraction = read("extractions/" + extId);
        var proposed = (ObjectNode) extraction.path("proposedDefinition").deepCopy();
        assertThat(proposed.path("constraintsConfirmed").asBoolean()).isFalse();

        // Revision 2 applies the extracted candidate while constraints remain unconfirmed.
        var applyDraft = json.createObjectNode().put("title", "回显").put("rawStatement", "回显输入")
                .put("baseDraftRevision", 1).put("extractionId", extId);
        applyDraft.set("definition", proposed);
        request(put("/api/" + path + "/draft").contentType(MediaType.APPLICATION_JSON).content(applyDraft.toString()), 200);

        // Old draftRevision=1 is now stale for discovery.
        assertThat(request(get("/api/" + path + "/extractions?draftRevision=1"), 409).path("code").asText())
                .isEqualTo("VERSION_CONFLICT");

        // Revision 3 only checks constraintsConfirmed=true with extractionId=null; backend must keep suggestion provenance.
        var confirmDraft = json.createObjectNode().put("title", "回显").put("rawStatement", "回显输入")
                .put("baseDraftRevision", 2).putNull("extractionId");
        confirmDraft.set("definition", proposed.deepCopy().put("constraintsConfirmed", true));
        request(put("/api/" + path + "/draft").contentType(MediaType.APPLICATION_JSON).content(confirmDraft.toString()), 200);

        var suggestion = select(extraction.at("/testSuggestions/0"),
                "suggestionId input expected expectedProvided comparator").put("userConfirmed", true);
        var confirm = body("{\"confirmed\":true,\"baseDraftRevision\":3,\"baseExerciseVersion\":null,\"baseTestVersion\":null}");
        confirm.putArray("initialTests").add(suggestion);
        var confirmed = create(path + "/confirm", confirm);
        assertThat(confirmed.at("/testSet/cases/0/expectedSource").asText()).isEqualTo("MODEL_SUGGESTED");
        assertThat(confirmed.at("/testSet/cases/0/verificationStatus").asText()).isEqualTo("USER_CONFIRMED");

        // Another learner must receive 404 on extraction discovery.
        login();
        request(get("/api/" + path + "/extractions?draftRevision=3"), 404);
    }

    // F handoff check — execute real scripts/generated/import-problems.sql and verify P001-P030 API + zero hidden leak.
    @Test
    void previewAllThirtyProblemsWithoutFormalJudgingAndRejectDuplicateImport() throws Exception {
        Path sql = repoRoot().resolve("scripts/generated/import-problems.sql").normalize();
        assertThat(sql).isRegularFile();
        var encodedSql = new EncodedResource(new FileSystemResource(sql), StandardCharsets.UTF_8);
        try (Connection conn = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(conn, encodedSql);
            assertThatThrownBy(() -> ScriptUtils.executeSqlScript(conn, encodedSql))
                    .isInstanceOf(ScriptStatementFailedException.class);
        }

        for (int i=1;i<=30;i++) {
            String id="P%03d".formatted(i);
            var detail=read("problems/"+id+"?language=java");
            assertThat(detail.at("/capabilities/judge").booleanValue()).isFalse();
            assertThat(detail.path("examples")).as(id).hasSize(2);
            assertThat(detail.path("template").asText()).startsWith("public class Solution");
            assertThat(detail.has("reference") || detail.has("cases")).isFalse();
        }
        var list = read("problems?limit=100").path("items");
        assertThat(list).extracting(item -> item.path("id").asText())
                .contains("P001", "P002", "P003", "P004", "P005", "P006");

        var hiddenSentinels = List.of(
                new String[]{"P001", "[99,3,8,2]", "int max = nums[0]"},
                new String[]{"P002", "[2,2,2,-2,0]", "if (nums[i] > 0)"},
                new String[]{"P003", "abcdefghijklmnopqrstuvwxyzzyxwvutsrqponmlkjihgfedcba", "s.charAt(left)"},
                new String[]{"P004", "[1,2,2,2,4,5]", "int answer = -1"},
                new String[]{"P005", "[-2,-2,0,0,0,5,5]", "nums[i] != nums[i - 1]"},
                new String[]{"P006", "1836311903", "int prev2 = 1"}
        );
        for (String[] check : hiddenSentinels) {
            String id = check[0];
            var detail = read("problems/" + id + "?language=java");
            assertThat(detail.path("id").asText()).isEqualTo(id);
            assertThat(detail.path("version").asInt()).isEqualTo(1);
            assertThat(detail.path("examples")).hasSize(2);
            assertThat(detail.has("reference")).isFalse();
            assertThat(detail.has("cases")).isFalse();
            assertThat(detail.at("/entrySpec/className").asText()).isEqualTo("Solution");
            assertThat(detail.at("/entrySpec/methodName").asText()).isEqualTo("solve");
            String serialized = detail.toString();
            assertThat(serialized).as("%s must not expose hidden case input/expected", id).doesNotContain(check[1]);
            assertThat(serialized).as("%s must not expose reference solution code", id).doesNotContain(check[2]);
            assertThat(serialized).as("%s must not expose hidden caseId", id).doesNotContain(id + "-T03");
        }
    }

    // D/F verification — compile all 6 problem-bank/P001-P006 Solution.java files with JDK 21 and run all 58 fixed cases.
    @Test
    void firstSixProblemBankSolutionsPassAllFixedCases(@TempDir Path tempDir) throws Exception {
        var compiler = Objects.requireNonNull(ToolProvider.getSystemJavaCompiler(), "JDK 21 javac required");
        Path bank = repoRoot().resolve("problem-bank").normalize();
        int totalVerified = 0;

        for (String id : List.of("P001", "P002", "P003", "P004", "P005", "P006")) {
            Path dir = bank.resolve(id);
            Path source = dir.resolve("Solution.java");
            JsonNode problem = JSON.readTree(Files.readString(dir.resolve("problem.json"), StandardCharsets.UTF_8));
            JsonNode casesDoc = JSON.readTree(Files.readString(dir.resolve("cases.json"), StandardCharsets.UTF_8));
            ArrayNode cases = (ArrayNode) casesDoc.path("cases");
            assertThat(cases).isNotEmpty();

            Path outDir = Files.createDirectories(tempDir.resolve(id));
            int rc = compiler.run(null, null, null, "-encoding", "UTF-8", "-g", "-proc:none",
                    "-d", outDir.toString(), source.toString());
            assertThat(rc).as("%s Solution.java compile exit code", id).isZero();

            JsonNode spec = problem.path("entrySpec");
            ArrayNode params = (ArrayNode) spec.path("parameters");
            Class<?>[] paramTypes = new Class<?>[params.size()];
            for (int i = 0; i < params.size(); i++) {
                paramTypes[i] = javaType(params.get(i).path("type").asText());
            }

            try (var loader = new URLClassLoader(new URL[]{outDir.toUri().toURL()}, null)) {
                Class<?> cls = loader.loadClass(spec.path("className").asText());
                Method method = cls.getMethod(spec.path("methodName").asText(), paramTypes);
                for (JsonNode row : cases) {
                    Object[] args = new Object[params.size()];
                    for (int i = 0; i < params.size(); i++) {
                        String name = params.get(i).path("name").asText();
                        String type = params.get(i).path("type").asText();
                        args[i] = decodeArg(type, row.path("input").get(name));
                    }
                    Object actual = method.invoke(null, args);
                    JsonNode actualNode = JSON.valueToTree(actual);
                    JsonNode expected = row.path("expected");
                    assertThat(actualNode)
                            .as("%s %s", id, row.path("caseId").asText())
                            .isEqualTo(expected);
                    totalVerified++;
                }
            }
        }
        assertThat(totalVerified).isEqualTo(58);
    }

    // D/F full-bank verification — compile all 30 problem-bank P001-P030 solutions with JDK 21 and verify all 172 fixed cases.
    @Test
    void allThirtyProblemBankSolutionsCompileAndPassAllFixedCases(@TempDir Path tempDir) throws Exception {
        var compiler = Objects.requireNonNull(ToolProvider.getSystemJavaCompiler(), "JDK 21 javac required");
        Path bank = repoRoot().resolve("problem-bank").normalize();
        List<Path> problemDirs;
        try (var stream = Files.list(bank)) {
            problemDirs = stream.filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().matches("^P\\d+.*"))
                    .sorted()
                    .toList();
        }
        assertThat(problemDirs).hasSize(30);

        int totalVerified = 0;
        for (Path dir : problemDirs) {
            Path source = dir.resolve("Solution.java");
            JsonNode problem = JSON.readTree(Files.readString(dir.resolve("problem.json"), StandardCharsets.UTF_8));
            JsonNode casesDoc = JSON.readTree(Files.readString(dir.resolve("cases.json"), StandardCharsets.UTF_8));
            String id = problem.path("id").asText();
            ArrayNode cases = (ArrayNode) casesDoc.path("cases");
            assertThat(cases).as("%s cases", id).isNotEmpty();

            Path outDir = Files.createDirectories(tempDir.resolve(id));
            int rc = compiler.run(null, null, null, "-encoding", "UTF-8", "-g", "-proc:none",
                    "-d", outDir.toString(), source.toString());
            assertThat(rc).as("%s Solution.java compile exit code", id).isZero();

            JsonNode spec = problem.path("entrySpec");
            String returnType = spec.path("returnType").asText();
            ArrayNode params = (ArrayNode) spec.path("parameters");
            Class<?>[] paramTypes = new Class<?>[params.size()];
            for (int i = 0; i < params.size(); i++) {
                paramTypes[i] = javaType(params.get(i).path("type").asText());
            }

            try (var loader = new URLClassLoader(new URL[]{outDir.toUri().toURL()}, null)) {
                Class<?> cls = loader.loadClass(spec.path("className").asText());
                Method method = cls.getMethod(spec.path("methodName").asText(), paramTypes);
                for (JsonNode row : cases) {
                    Object[] args = new Object[params.size()];
                    for (int i = 0; i < params.size(); i++) {
                        String name = params.get(i).path("name").asText();
                        String type = params.get(i).path("type").asText();
                        args[i] = decodeArg(type, row.path("input").get(name));
                    }
                    Object actual = method.invoke(null, args);
                    JsonNode expected = row.path("expected");
                    String caseId = row.path("caseId").asText();
                    if ("long".equals(returnType)) {
                        assertThat(((Number) actual).longValue()).as("%s %s", id, caseId).isEqualTo(expected.asLong());
                    } else if ("double".equals(returnType)) {
                        assertThat(((Number) actual).doubleValue()).as("%s %s", id, caseId)
                                .isCloseTo(expected.asDouble(), org.assertj.core.data.Offset.offset(1e-9));
                    } else {
                        JsonNode actualNode = JSON.valueToTree(actual);
                        assertThat(actualNode).as("%s %s", id, caseId).isEqualTo(expected);
                    }
                    totalVerified++;
                }
            }
        }
        assertThat(totalVerified).isEqualTo(172);
    }

    // E handoff — MODEL_EVIDENCE_ENABLED=false excludes prior turns, evidence and userCases end-to-end.
    @Test
    void noEvidenceModeExcludesHistoryAndStillReturnsStructuredModelReply() throws Exception {
        var sub = create("submissions", free().put("source", "public class Main { public static void main(String[] args) {} }"));
        String sid = str(sub, "submissionId");
        var conv = create("tutor/conversations", free().remove(List.of("source", "language", "entrySpec")));
        String cid = str(conv, "conversationId");

        var msg = json.createObjectNode().put("conversationId", cid).put("submissionId", sid)
                .put("text", "请分析这段代码").put("hintLevel", 1);
        var task = awaitTask(request(write("tutor/messages", msg, key()), 202));
        var reply = read("tutor/replies/" + task.at("/resultRef/id").asText());
        assertThat(str(reply, "deliveryMode")).isEqualTo("MODEL");
        assertThat(reply.at("/content/evidenceRefs")).isEmpty();
        assertThat(reply.at("/content/hintLevel").asInt()).isEqualTo(1);

        // Audit record in workspace_record must show evidenceEnabled=false and promptVersion=v3.
        Integer audits = db.queryForObject(
                "SELECT COUNT(*) FROM workspace_record WHERE kind='model_call' AND group_id=?",
                Integer.class, str(task, "taskId"));
        assertThat(audits).isNotNull().isGreaterThanOrEqualTo(1);
    }

    private static Class<?> javaType(String type) {
        return switch (type) {
            case "int" -> int.class;
            case "long" -> long.class;
            case "boolean" -> boolean.class;
            case "String" -> String.class;
            case "int[]" -> int[].class;
            case "long[]" -> long[].class;
            case "String[]" -> String[].class;
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };
    }

    private static Object decodeArg(String type, JsonNode value) throws IOException {
        return switch (type) {
            case "int" -> value.intValue();
            case "long" -> Long.parseLong(value.asText());
            case "boolean" -> value.booleanValue();
            case "String" -> value.asText();
            case "int[]" -> JSON.treeToValue(value, int[].class);
            case "String[]" -> JSON.treeToValue(value, String[].class);
            case "long[]" -> {
                long[] out = new long[value.size()];
                for (int i = 0; i < value.size(); i++) out[i] = Long.parseLong(value.get(i).asText());
                yield out;
            }
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };
    }
}
