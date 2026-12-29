package cn.edu.smartcoding.runner.api;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"runner.enabled=true","runner.trace-enabled=true","runner.service-token=fixture"})
@AutoConfigureMockMvc
class RunnerFlowTest {
    // MockMvc has no listening socket. Only the fixed source strings in this test run locally.
    @TestConfiguration
    static class Fixtures {
        @Bean @Primary Sandbox testSandbox() {
            if (Boolean.getBoolean("dockerTests")) return new Sandbox();
            return new Sandbox() {
                @Override String classpath(Path dir) {
                    return System.getProperty("java.class.path")+File.pathSeparator+dir;
                }
                @Override List<String> command(String name,Path dir,boolean compile,List<String> args) {
                    var cmd=new ArrayList<>(args);
                    cmd.set(0,Path.of(System.getProperty("java.home"),"bin",args.getFirst()).toString());
                    return cmd;
                }
                @Override void terminate(Process process,String name) throws Exception {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly().waitFor();
                }
            };
        }
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static final String ROOT="/internal/runner/jobs";
    static final String MAIN="""
        public class Main {
          public static void main(String[] args) {
            int n = new java.util.Scanner(System.in).nextInt();
            System.out.println(n * n);
          }
        }
        """;
    static final String METHOD="""
        public class Solution {
          public static int solve(int[] nums) {
            int x = inc(nums[0]);
            nums[0] = x;
            return nums[0];
          }
          static int inc(int x) {
            return x == 41 ? inc(40) + 1 : x + 1;
          }
        }
        """;
    ObjectNode job(String source,String mode) throws Exception {
        boolean method=source.contains("class Solution");
        var j=json.createObjectNode().put("jobId","j-"+UUID.randomUUID()).put("attemptId","attempt-1")
            .put("taskId","t1").put("submissionId","s1").put("sourceType","FREE_CODE").put("language","java")
            .putNull("problemId").putNull("problemVersion").putNull("exerciseId").putNull("exerciseVersion").putNull("testVersion")
            .put("sourceCode",source).put("runnerVersion","java-21-r1").put("mode",mode)
            .put("codeHash",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8))))
            .put("resourceProfile","TRACE".equals(mode)?"TRACE":"NORMAL").put("deadlineAt",Instant.now().plusSeconds(80).toString())
            .putNull("inputRef").putNull("input").putNull("testScope").putNull("testSuite").putNull("traceOptions");
        j.putObject("entrySpec").put("mode",method?"JAVA_METHOD":"JAVA_MAIN").put("className",method?"Solution":"Main")
            .put("methodName",method?"solve":"main").put("returnType",method?"int":"void").putArray("parameters")
            .addObject().put("name",method?"nums":"args").put("type",method?"int[]":"String[]");
        if (mode.equals("RUN") || mode.equals("TRACE")) {
            var input=j.put("inputRef","in1").putObject("input");
            if (method) input.putArray("nums").add(41); else input.put("stdin","3\n");
        }
        if (mode.equals("TRACE")) j.putObject("traceOptions").put("traceId","tr1").put("maxEvents",80)
                .put("maxStackDepth",8).put("maxArrayElements",8);
        return j;
    }
    JsonNode call(String path,ObjectNode body,int status) throws Exception {
        var req=body==null ? get(ROOT+path) : post(ROOT+path).contentType("application/json").content(body.toString());
        var response=mvc.perform(req.header("Authorization","Bearer fixture")).andReturn().getResponse();
        var result=json.readTree(response.getContentAsByteArray());
        assertThat(response.getStatus()).as(result.toString()).isEqualTo(status);
        return status>=400?result:result.get("data");
    }
    JsonNode execute(ObjectNode job) throws Exception {
        var path="/"+job.path("jobId").asText();
        var accepted=call("",job,202);
        assertThat(call("",job,202)).isEqualTo(accepted);
        for(int i=0;i<450;i++) {
            var state=call(path,null,200);
            if (state.hasNonNull("finishedAt")) {
                assertThat(state.path("status").asText()).as(state.toString()).isEqualTo("SUCCEEDED");
                assertThat(state.path("cleanupState").asText()).isEqualTo("CLEANED");
                return state;
            }
            Thread.sleep(150);
        }
        throw new AssertionError("job timed out");
    }
    @Test void mainAndMethod() throws Exception {
        assertThat(execute(job(MAIN,"RUN")).at("/result/run/stdout").asText().trim()).isEqualTo("9");
        var debug=METHOD.replace("return nums[0];","System.out.print(\"value=42\"); return nums[0];");
        var result=execute(job(debug,"RUN")).at("/result/run");
        assertThat(result.path("returnValue").asInt()).isEqualTo(42);
        assertThat(result.path("stdout").asText()).isEqualTo("value=42");
        assertThat(result.path("stderr").asText()).isEmpty();
    }
    @Test void compilationErrorHasSourceAndLineOnly() throws Exception {
        var state=execute(job("public class Main { broken }","COMPILE"));
        assertThat(state.path("verdict").asText()).isEqualTo("COMPILE_ERROR");
        assertThat(state.at("/result/diagnostics/0/line").asInt()).isOne();
        assertThat(state.at("/result/diagnostics/0/source").asText()).isEqualTo("Main.java");
    }
    @Test void traceHasRealLocalsArrayChangesAndInvocation() throws Exception {
        var j=job(METHOD,"TRACE");
        var state=execute(j);
        assertThat(state.path("executionStatus").asText()).isEqualTo("COMPLETED");
        String path="/"+j.get("jobId").asText()+"/trace-events";
        var first=call(path+"?limit=1",null,200);
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        var page=call(path+"?afterEventId=1",null,200);
        var events=page.get("items");
        assertThat(events.get(0).path("eventId").asInt()).isEqualTo(2);
        assertThat(events).anyMatch(e->e.path("line").asInt()==5 && e.at("/locals/x").asInt()==42
                && e.at("/arrays/nums/0").asInt()==42 && e.path("changed").size()>0);
        assertThat(events).anyMatch(e->e.path("depth").asInt()==3 && e.at("/stack/0/method").asText().equals("Solution.inc"));
    }
    @Test void exceptionAndTruncation() throws Exception {
        var j=job(METHOD,"TRACE");
        ((ArrayNode)j.at("/input/nums")).removeAll();
        execute(j);
        assertThat(call("/"+j.get("jobId").asText()+"/trace-events",null,200).get("items"))
                .anyMatch(e->e.at("/exception/type").asText().endsWith("ArrayIndexOutOfBoundsException"));
        j=job(METHOD,"TRACE");
        ((ObjectNode)j.get("traceOptions")).put("maxEvents",2);
        execute(j);
        assertThat(call("/"+j.get("jobId").asText()+"/trace-events",null,200).at("/items/1/truncationReason").asText())
                .isEqualTo("EVENT_LIMIT");
    }
    ObjectNode suite(boolean custom) throws Exception {
        var j=job(METHOD,"TEST").put("testVersion",1);
        if (custom) j.put("sourceType","CUSTOM").put("exerciseId","ex").put("exerciseVersion",1).put("testScope","USER_TESTS");
        else j.put("sourceType","CURATED").put("problemId","p").put("problemVersion",1).put("testScope","ALL");
        var s=j.putObject("testSuite").put("suiteId","suite");
        JobContract.CONTEXT.forEach(k->s.set(k,j.get(k)));
        var schema=s.putObject("inputSchema").put("type","object").put("additionalProperties",false);
        schema.putArray("required").add("nums");
        schema.putObject("properties").putObject("nums").put("type","array").putObject("items").put("type","integer");
        s.putObject("outputSchema").put("type","integer");
        var rows=s.putArray("cases");
        for(int i=0;i<2;i++) {
            boolean hidden=!custom && i==1;
            var c=rows.addObject().put("caseId","c"+i).put("visibility",hidden?"HIDDEN":"PUBLIC")
                    .put("inputRef",hidden?null:"i"+i).put("expected",i+1).put("expectedProvided",true).put("comparisonEligible",true)
                    .put("expectedSource",custom?"USER":"REVIEWED_REFERENCE").put("verificationStatus",custom?"USER_CONFIRMED":"REVIEWED");
            c.putObject("input").putArray("nums").add(i);
            c.putObject("comparator").put("type","EXACT_JSON").put("ignoreOneFinalNewline",false);
        }
        return j;
    }
    @Test void hiddenDataAndPersonalVerdicts() throws Exception {
        var official=execute(suite(false));
        assertThat(official.get("verdict").asText()).isEqualTo("PASSED_TESTS");
        var hidden=official.at("/result/tests/caseResults/1");
        for (String field:List.of("inputRef","expected","actual")) assertThat(hidden.get(field).isNull()).isTrue();
        var personal=suite(true);
        assertThat(execute(personal).get("verdict").asText()).isEqualTo("PASSED_USER_TESTS");
        var bad=suite(true);
        ((ObjectNode)bad.at("/testSuite/cases/0")).put("expected",88);
        assertThat(execute(bad).get("verdict").asText()).isEqualTo("EXPECTED_MISMATCH");
    }
    @Test void timeAndOutputLimitsDoNotCountAsPassing() throws Exception {
        String loop=MAIN.replace("System.out.println(n * n);","while(true) n++;");
        assertThat(execute(job(loop,"RUN")).path("verdict").asText()).isEqualTo("TIME_LIMIT");
        String flood=MAIN.replace("System.out.println(n * n);","System.out.print(\"x\".repeat(100000));");
        for (int attempt=0;attempt<3;attempt++)
            assertThat(execute(job(flood,"RUN")).path("verdict").asText()).isEqualTo("OUTPUT_LIMIT");
        assertThat(execute(job(MAIN,"RUN")).at("/result/run/stdout").asText().trim()).isEqualTo("9");
    }
    @Test void observedCaseAndSampleNeverGiveOfficialPass() throws Exception {
        var sample=suite(false).put("testScope","SAMPLE");
        ((ArrayNode)sample.at("/testSuite/cases")).remove(1);
        assertThat(execute(sample).path("verdict").asText()).isEqualTo("NOT_APPLICABLE");
        var observed=suite(true);
        ((ObjectNode)observed.at("/testSuite/cases/1")).put("expectedProvided",false).put("comparisonEligible",false)
                .putNull("expected").putNull("expectedSource").put("verificationStatus","UNVERIFIED");
        var state=execute(observed);
        assertThat(state.at("/result/tests/observationTotal").asInt()).isOne();
        assertThat(state.at("/result/tests/caseResults/1/matched").isNull()).isTrue();
    }

    @Test void validateAndCancel() throws Exception {
        var job=job(MAIN,"RUN");
        assertThat(call("",job.deepCopy().put("codeHash","wrong"),409).get("code").asText()).isEqualTo("HASH_MISMATCH");
        var bad=suite(true);
        ((ObjectNode)bad.at("/testSuite/cases/0")).put("visibility","HIDDEN");
        assertThat(call("",bad,422).get("code").asText()).isEqualTo("TEST_SUITE_INVALID");
        call("",job,202);
        assertThat(call("",job.deepCopy().put("taskId","other"),409).get("code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
        String path="/"+job.get("jobId").asText();
        var cancel=json.createObjectNode().put("attemptId","attempt-1").put("reason","PARENT_TERMINATED");
        assertThat(call(path+"/cancel",cancel,200).get("cancelAccepted").asBoolean()).isTrue();
        assertThat(call(path+"/cancel",cancel,200).get("cancelAccepted").asBoolean()).isFalse();
        for (int i=0;i<100;i++) {
            var state=call(path,null,200);
            assertThat(state.get("status").asText()).isEqualTo("CANCELLED");
            if (state.get("cleanupState").asText().equals("CLEANED")) return;
            Thread.sleep(100);
        }
        fail("cleanup did not finish");
    }
}
