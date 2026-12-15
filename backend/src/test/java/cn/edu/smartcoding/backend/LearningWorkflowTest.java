package cn.edu.smartcoding.backend;

import static cn.edu.smartcoding.backend.common.Fields.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.sun.net.httpserver.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:learning;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa","spring.datasource.password=","spring.datasource.driver-class-name=org.h2.Driver",
    "app.runner.enabled=true","app.runner.service-token=test-only","app.runner.trace-enabled=true",
    "app.model.enabled=true","app.model.api-key=test-only","app.model.name=fixture"
})
@AutoConfigureMockMvc
class LearningWorkflowTest extends WorkspaceRequests {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final HttpServer server=start();
    private static final Map<String,ObjectNode> jobs=new ConcurrentHashMap<>();
    private static final AtomicInteger requests=new AtomicInteger();
    private static final CountDownLatch blocked=new CountDownLatch(1), release=new CountDownLatch(1);
    @Autowired JdbcTemplate db;

    private static HttpServer start() {
        try {
            var http=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            http.createContext("/internal/runner/jobs",LearningWorkflowTest::runner);
            http.createContext("/v1/chat/completions",LearningWorkflowTest::model);
            http.start();
            return http;
        } catch (IOException e) { throw new IllegalStateException(e); }
    }
    @DynamicPropertySource static void configure(DynamicPropertyRegistry registry) {
        String url="http://127.0.0.1:"+server.getAddress().getPort();
        registry.add("app.runner.base-url",() -> url);
        registry.add("app.model.base-url",() -> url);
    }
    @AfterAll static void stop() { release.countDown(); server.stop(0); }
    private static void send(HttpExchange exchange,JsonNode body) throws IOException {
        byte[] bytes=JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type","application/json");
        exchange.sendResponseHeaders(200,bytes.length);
        try (var out=exchange.getResponseBody()) { out.write(bytes); }
    }
    private static void model(HttpExchange exchange) throws IOException {
        var input=JSON.readTree(exchange.getRequestBody());
        var prompt=JSON.readTree(input.at("/messages/1/content").asText());
        ObjectNode answer=JSON.createObjectNode();
        if (prompt.has("statement")) {
            answer.set("proposedDefinition",definition());
            answer.putArray("fieldSources").addObject().put("field","statement").put("origin","USER_TEXT").put("quote","回显");
            answer.putArray("ambiguities");
            answer.putArray("testSuggestions").addObject().put("expectedProvided",true).put("expected","abc")
                    .putObject("input").put("stdin","abc");
        } else if (prompt.path("evidence").isEmpty() || prompt.path("text").asText().equals("重复补测")) {
            answer.putObject("runTests").put("testScope","USER_TESTS")
                    .put("submissionId",prompt.at("/submission/submissionId").asText());
        } else {
            answer.put("diagnosis","仅用户用例匹配").put("hintLevel",1).put("hintText","核对期望");
            answer.putArray("sourceRefs");
            answer.putArray("evidenceRefs").add(prompt.at("/evidence/0/evidenceId").asText());
            answer.putObject("nextAction").put("type","NONE").put("label","继续");
        }
        var result=JSON.createObjectNode().put("id","test").put("object","chat.completion").put("model","fixture").put("created",1);
        result.putObject("usage").put("prompt_tokens",15).put("completion_tokens",10).put("total_tokens",25);
        result.putArray("choices").addObject().put("index",0).put("finish_reason","stop")
                .putObject("message").put("role","assistant").put("content",answer.toString());
        send(exchange,result);
    }
    private static ObjectNode definition() throws IOException {
        return JSON.readValue("""
          {"title":"回显","statement":"回显输入","constraints":[],"constraintsConfirmed":true,"constraintSchema":null,
           "entrySpec":{"mode":"JAVA_MAIN","className":"Main","methodName":"main","returnType":"void",
             "parameters":[{"name":"args","type":"String[]"}]},
           "inputSchema":{"type":"object","required":["stdin"],"additionalProperties":false,
                          "properties":{"stdin":{"type":"string"}}},"outputSchema":{"type":"string"}}
          """,ObjectNode.class);
    }
    private static void runner(HttpExchange exchange) throws IOException {
        if (!"Bearer test-only".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            exchange.sendResponseHeaders(401,-1); exchange.close(); return;
        }
        var path=exchange.getRequestURI().getPath();
        var response=JSON.createObjectNode().put("code","OK");
        ObjectNode data;
        if (path.endsWith("/jobs")) {
            var job=JSON.readValue(exchange.getRequestBody(),ObjectNode.class);
            if ("busy-test".equals(job.path("sourceCode").asText())) {
                byte[] error=JSON.writeValueAsBytes(JSON.createObjectNode().put("code","RUNNER_BUSY").put("message","private"));
                exchange.sendResponseHeaders(429,error.length);
                try (var out=exchange.getResponseBody()) { out.write(error); }
                return;
            }
            jobs.put(str(job,"jobId"),job);
            requests.incrementAndGet();
            data=select(job,"jobId attemptId taskId").put("status","QUEUED");
        } else {
            var job=jobs.get(path.split("/")[4]);
            data=select(job,CONTEXT+" jobId taskId attemptId submissionId codeHash runnerVersion mode")
                    .put("status","SUCCEEDED").put("toolStatus","SUCCESS").put("cleanupState","CLEANED")
                    .put("executionStatus","COMPLETED").put("verdict","NOT_APPLICABLE");
            var result=data.putObject("result").put("compileDurationMs",1);
            result.putArray("diagnostics");
            if (path.endsWith("/cancel")) {
                data.put("status","CANCELLED").put("cancelAccepted",true);
            } else if (path.endsWith("/trace-events")) {
                data=JSON.createObjectNode().put("hasMore",false).put("nextAfterEventId",1);
                data.putArray("items").add(select(job,"submissionId inputRef").put("eventId",1).put("kind","LOCATION")
                        .put("traceId",job.at("/traceOptions/traceId").asText()).put("line",1).put("phase","BEFORE_LOCATION").put("truncated",false));
            } else if ("TRACE".equals(str(job,"mode"))) {
                result.put("traceId",job.at("/traceOptions/traceId").asText());
            } else if ("TEST".equals(str(job,"mode"))) {
                var cases=job.at("/testSuite/cases");
                boolean curated="CURATED".equals(str(job,"sourceType"));
                data.put("verdict",curated ? "PASSED_TESTS" : "PASSED_USER_TESTS");
                int n=cases.size();
                var tests=result.putObject("tests").put("scope",str(job,"testScope")).put("complete",true)
                        .put("total",n).put("executed",n).put("passed",n).put("comparisonTotal",n).put("compared",n)
                        .put("matched",n).put("observationTotal",0).put("stdout","").put("stderr","").put("durationMs",1);
                for (var c : cases) {
                    var row=select(c,"caseId inputRef visibility expectedProvided expectedSource verificationStatus comparisonEligible")
                            .put("executionStatus","COMPLETED").put("matched",true);
                    row.putObject("actual").put("executionStatus","COMPLETED").put("value","abc").put("stderr","");
                    tests.withArray("caseResults").add(row);
                }
            } else if ("block".equals(job.path("sourceCode").asText())) {
                blocked.countDown();
                try { release.await(5,TimeUnit.SECONDS); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
        }
        response.set("data",data);
        send(exchange,response);
    }
    private ObjectNode run(String path,ObjectNode body) throws Exception {
        var task=request(write(path,body,key()),202);
        var done=awaitTask(task);
        return read("evidence/"+done.at("/resultRef/id").asText());
    }
    private String newExercise() throws Exception {
        return "exercises/"+str(create("exercises",body("""
            {"title":"回显","rawStatement":"回显输入","entryMode":"JAVA_MAIN","language":"java"}
            """)),"exerciseId");
    }

    @Test void discoverOnlyOwnCurrentRevisionIncludingOldUngroupedTasks() throws Exception {
        String path=newExercise();
        String lookup=path+"/extractions?draftRevision=1";
        assertThat(read(lookup).path("task").isNull()).isTrue();
        request(get("/api/"+path+"/extractions"),400);
        request(get("/api/"+lookup+"&draftRevision=1"),400);
        request(get("/api/"+path+"/extractions?draftRevision=0"),400);
        var task=request(write(path+"/extractions",body("{\"draftRevision\":1}"),key()),202);
        assertThat(read(lookup).at("/task/taskId")).isEqualTo(task.get("taskId"));
        var done=awaitTask(task);
        assertThat(read(lookup).get("latestExtractionId")).isEqualTo(done.at("/resultRef/id"));
        db.update("UPDATE workspace_record SET group_id=NULL WHERE record_id=?",str(task,"taskId"));
        assertThat(read(lookup).at("/task/taskId")).isEqualTo(task.get("taskId"));
        assertThat(read(newExercise()+"/extractions?draftRevision=1").path("task").isNull()).isTrue();
        login();
        request(get("/api/"+lookup),404);
    }

    @Test void retainSuggestionOnlyForUnchangedConstraintConfirmation() throws Exception {
        String path=newExercise();
        var task=request(write(path+"/extractions",body("{\"draftRevision\":1}"),key()),202);
        String ext=awaitTask(task).at("/resultRef/id").asText();
        var result=read("extractions/"+ext);
        var draft=json.createObjectNode().put("title","回显").put("rawStatement","回显输入").put("baseDraftRevision",1).put("extractionId",ext);
        draft.set("definition",result.get("proposedDefinition"));
        String url="/api/"+path+"/draft";
        request(put(url).contentType(MediaType.APPLICATION_JSON).content(draft.toString()),200);
        request(get("/api/"+path+"/extractions?draftRevision=1"),409);
        assertThat(read(path+"/extractions?draftRevision=2").path("task").isNull()).isTrue();
        draft.put("baseDraftRevision",2).putNull("extractionId");
        draft.set("definition",definition());
        var saved=request(put(url).contentType(MediaType.APPLICATION_JSON).content(draft.toString()),200);
        assertThat(saved.path("extractionId").asText()).isEqualTo(ext);
        var confirm=body("{\"confirmed\":true,\"baseDraftRevision\":3,\"baseExerciseVersion\":null,\"baseTestVersion\":null}");
        var example=select(result.at("/testSuggestions/0"),"input expected expectedProvided comparator suggestionId").put("userConfirmed",true);
        confirm.putArray("initialTests").add(example);
        example.put("expected","different");
        request(write(path+"/confirm",confirm,key()),400);
        example.put("expected","abc");
        var version=create(path+"/confirm",confirm);
        assertThat(version.at("/testSet/cases/0/expectedSource").asText()).isEqualTo("MODEL_SUGGESTED");
        draft.put("baseDraftRevision",3).put("rawStatement","改题面");
        assertThat(request(put(url).contentType(MediaType.APPLICATION_JSON).content(draft.toString()),200)
                .path("extractionId").isNull()).isTrue();
        confirm.put("baseDraftRevision",4).put("baseExerciseVersion",1).put("baseTestVersion",1);
        request(write(path+"/confirm",confirm,key()),409);
    }

    @Test void extractConfirmThenTestFrozenVersionAndTutorOnce() throws Exception {
        String ex=create("exercises",body("""
            {"title":"回显","rawStatement":"回显输入","entryMode":"JAVA_MAIN","language":"java"}
            """)).get("exerciseId").asText();
        String path="exercises/"+ex;
        var task=request(write(path+"/extractions",body("{\"draftRevision\":1}"),key()),202);
        String ext=awaitTask(task).at("/resultRef/id").asText();
        var audit=body(db.queryForObject("SELECT payload FROM workspace_record WHERE kind='model_call' AND group_id=?",
                String.class,str(task,"taskId")));
        assertThat(audit.path("promptVersion").asText()).isEqualTo("v0");
        assertThat(audit.path("model").asText()).isEqualTo("fixture");
        assertThat(audit.path("totalTokens").asInt()).isEqualTo(25);
        assertThat(audit.path("durationMs").asLong(-1)).isNotNegative();
        assertThat(audit.toString()).doesNotContain("test-only","回显");
        var extraction=read("extractions/"+ext);
        assertThat(extraction.at("/proposedDefinition/constraintsConfirmed").asBoolean()).isFalse();
        assertThat(extraction.at("/testSuggestions/0/verificationStatus").asText()).isEqualTo("UNVERIFIED");
        var draft=json.createObjectNode().put("title","回显").put("rawStatement","回显输入").put("baseDraftRevision",1).put("extractionId",ext);
        draft.set("definition",definition());
        request(put("/api/"+path+"/draft").contentType(MediaType.APPLICATION_JSON).content(draft.toString()),200);
        assertThat(read("extractions/"+ext).get("status").asText()).isEqualTo("STALE");
        var confirm=body("{\"confirmed\":true,\"baseDraftRevision\":2,\"baseExerciseVersion\":null,\"baseTestVersion\":null}");
        var example=select(extraction.at("/testSuggestions/0"),"input expected expectedProvided comparator suggestionId").put("userConfirmed",true);
        confirm.putArray("initialTests").add(example);
        var v1=create(path+"/confirm",confirm);
        assertThat(v1.at("/testSet/cases/0/expectedSource").asText()).isEqualTo("MODEL_SUGGESTED");
        var code=free().put("sourceType","CUSTOM").put("exerciseId",ex).put("exerciseVersion",1).put("testVersion",1);
        var sub=create("submissions",code);
        String sid=str(sub,"submissionId");
        var update=body("{\"exerciseVersion\":1,\"baseTestVersion\":1,\"cases\":[]}");
        request(put("/api/"+path+"/tests").contentType(MediaType.APPLICATION_JSON).content(update.toString()),201);
        var ev=run("submissions/"+sid+"/runs",body("{\"scope\":\"USER_TESTS\"}"));
        assertThat(ev.path("verdict").asText()).isEqualTo("PASSED_USER_TESTS");
        assertThat(ev.at("/data/cases/0/expectedSource").asText()).isEqualTo("MODEL_SUGGESTED");
        assertThat(read(path).path("practiceStatus").asText()).isEqualTo("NOT_STARTED");
        assertThat(read("learning/profile").at("/recentCompletions/0/validationBasis").asText()).isEqualTo("USER_CASES");
        var cid=str(create("tutor/conversations",context(code)),"conversationId");
        // The new submission has no evidence. Only its own tool result may enter the prompt.
        String second=str(create("submissions",code.put("source","second")),"submissionId");
        var question=json.createObjectNode().put("conversationId",cid).put("submissionId",second).put("text","提示").put("hintLevel",1);
        var unrelated=question.deepCopy();
        unrelated.putArray("evidenceRefs").add(str(ev,"evidenceId"));
        request(write("tutor/messages",unrelated,key()),422);
        int before=requests.get();
        var replyTask=awaitTask(request(write("tutor/messages",question,key()),202));
        var reply=read("tutor/replies/"+replyTask.at("/resultRef/id").asText());
        assertThat(str(reply,"deliveryMode")).isEqualTo("MODEL");
        assertThat(requests.get()-before).isOne();
        var again=awaitTask(request(write("tutor/messages",question,key()),202));
        assertThat(again.path("resultRef").isObject()).isTrue();
        assertThat(requests.get()-before).isOne();
        var repeated=request(write("tutor/messages",question.put("text","重复补测"),key()),202);
        var denied=awaitTerminal(repeated);
        assertThat(denied.at("/error/code").asText()).isEqualTo("TOOL_BUDGET_EXCEEDED");
        assertThat(requests.get()-before).isEqualTo(2);
        String newer=str(create("submissions",code.put("testVersion",2)),"submissionId");
        request(write("submissions/"+newer+"/runs",body("{\"scope\":\"USER_TESTS\"}"),key()),409);
        request(write("tutor/messages",question.put("submissionId",newer),key()),409);
        request(write("submissions/"+newer+"/counterexamples",body("{}"),key()),409);
        login();
        request(get("/api/evidence/"+str(ev,"evidenceId")),404);
        request(get("/api/extractions/"+ext),404);
    }

    @Test void acceptedTaskPreservesWorkerError() throws Exception {
        var sid=str(create("submissions",free().put("source","busy-test")),"submissionId");
        var task=request(write("submissions/"+sid+"/runs",body("{\"scope\":\"COMPILE\"}"),key()),202);
        var failed=awaitTerminal(task);
        assertThat(failed.path("state").asText()).isEqualTo("FAILED");
        assertThat(failed.at("/error/code").asText()).isEqualTo("QUEUE_FULL");
        assertThat(failed.path("cleanupState").asText()).isEqualTo("CLEANED");
        assertThat(failed.at("/error/retryable").asBoolean()).isTrue();
        assertThat(failed.toString()).doesNotContain("private");
    }

    @Test void cancelRunningTaskAndRejectLateResults() throws Exception {
        String sid=str(create("submissions",free().put("source","block")),"submissionId");
        String path="submissions/"+sid+"/runs", key=key();
        var payload=body("{\"scope\":\"COMPILE\"}");
        var task=request(write(path,payload,key),202);
        assertThat(request(write(path,payload,key),202)).isEqualTo(task);
        assertThat(blocked.await(5,TimeUnit.SECONDS)).isTrue();
        String url="tasks/"+str(task,"taskId");
        var cancelled=request(write(url+"/cancel",body("{}"),key()),200);
        release.countDown();
        assertThat(cancelled.path("cancelApplied").asBoolean()).isTrue();
        assertThat(request(write(url+"/cancel",body("{}"),key()),200).path("cancelApplied").asBoolean()).isFalse();
        var latest=read(url);
        assertThat(str(latest,"state")).isEqualTo("CANCELLED");
        assertThat(latest.path("resultRef").isNull()).isTrue();
        assertThat(read("learning/profile").path("recentActivities").size()).isZero();
    }

    @Test void publishedContentAndResultsHidePrivateValuesAndReferenceRequiresConfirmation() throws Exception {
        String problem="echo-fixture";
        var suite=body("""
            {"cases":[{"caseId":"hidden","visibility":"HIDDEN","input":{"stdin":"secret"},"expected":"secret",
            "comparator":{"type":"EXACT_TEXT","ignoreOneFinalNewline":false}}]}
            """);
        db.update("INSERT INTO published_problem VALUES(?,1,1,?,?,?,?)",problem,definition().toString(),
                "{\"topics\":[\"io\"],\"difficulty\":\"BASIC\",\"template\":\"stub\"}",suite.get("cases").toString(),
                "{\"source\":\"reference-only\",\"explanation\":\"echo\"}");
        var detail=read("problems/"+problem+"?language=java");
        assertThat(detail.toString()).doesNotContain("secret","reference-only");
        var sub=create("submissions",free().put("sourceType","CURATED").put("problemId",problem)
                .put("problemVersion",1).put("testVersion",1));
        String path="submissions/"+str(sub,"submissionId");
        request(write(path+"/reference-view",body("{\"confirmed\":false}"),key()),400);
        request(write(path+"/reference-view",body("{\"confirmed\":true}"),key()),200);
        var evidence=run(path+"/runs",body("{\"scope\":\"ALL\"}"));
        assertThat(str(evidence,"verdict")).isEqualTo("PASSED_TESTS");
        assertThat(evidence.toString()).doesNotContain("secret","reference-only");
        assertThat(evidence.at("/data/cases/0/expected").isNull()).isTrue();
        assertThat(evidence.at("/data/cases/0/inputRef").isNull()).isTrue();
        assertThat(evidence.at("/data/cases/0/actual").isNull()).isTrue();
        assertThat(read("learning/profile").at("/recentCompletions/0/completionMode").asText()).isEqualTo("AFTER_REFERENCE");
    }

    @Test void traceOnlyUsesThisSubmissionsPublicInput() throws Exception {
        String sid=str(create("submissions",free()),"submissionId");
        var input=create("submissions/"+sid+"/inputs",body("{\"value\":{\"stdin\":\"x\"}}"));
        var ref=select(input,"inputRef");
        String other=str(create("submissions",free()),"submissionId");
        request(write("submissions/"+other+"/traces",ref,key()),409);
        var ev=run("submissions/"+sid+"/traces",ref);
        String path="traces/"+ev.at("/data/traceId").asText();
        assertThat(read(path)).isEqualTo(ev.get("data"));
        assertThat(read(path+"/events").at("/items/0/eventId").asInt()).isEqualTo(1);
        assertThat(read(path+"/events?afterEventId=1").get("items").isEmpty()).isTrue();
    }
}
