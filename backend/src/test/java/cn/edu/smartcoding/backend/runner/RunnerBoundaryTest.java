package cn.edu.smartcoding.backend.runner;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.exercise.ExerciseDefinition;
import cn.edu.smartcoding.backend.problem.ProblemCatalog.Problem;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.*;

class RunnerBoundaryTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void workerRejectingJobsDisablesBothRunAndTrace() throws Exception {
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                byte[] response="{\"code\":\"RUNNER_UNAVAILABLE\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(503,response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            var config=new cn.edu.smartcoding.backend.config.AppProperties.Runner(
                    "http://127.0.0.1:"+server.getAddress().getPort(),"fixture");
            var client=new RunnerClient(new cn.edu.smartcoding.backend.config.AppProperties(null,null,config),
                    json,true,true);
            assertThat(client.available()).isTrue();
            assertThatThrownBy(()->client.execute(json.createObjectNode().put("jobId","job-test"),
                    java.time.Instant.now().plusSeconds(5))).isInstanceOf(ApiException.class);
            assertThat(client.available()).isFalse();
            assertThat(client.traceAvailable()).isFalse();
        } finally { server.stop(0); }
    }

    @ParameterizedTest
    @CsvSource({
        "409,HASH_MISMATCH,CONTEXT_MISMATCH,false",
        "409,VERSION_MISMATCH,CONTEXT_MISMATCH,false",
        "409,IDEMPOTENCY_CONFLICT,IDEMPOTENCY_CONFLICT,false",
        "409,TRACE_NOT_READY,TASK_NOT_READY,true",
        "422,CAPABILITY_UNAVAILABLE,CAPABILITY_UNSUPPORTED,false",
        "422,TEST_SUITE_INVALID,RUNNER_UNAVAILABLE,true",
        "422,INPUT_INVALID,INPUT_INVALID,false",
        "429,RUNNER_BUSY,QUEUE_FULL,true",
        "503,RUNNER_UNAVAILABLE,RUNNER_UNAVAILABLE,true",
        "401,RUNNER_UNAUTHORIZED,RUNNER_UNAVAILABLE,true",
        "500,HASH_MISMATCH,RUNNER_UNAVAILABLE,true"
    })
    void mapKnownWorkerFailures(int status, String code, String expected, boolean retryable) {
        var failure=RunnerClient.failure(status,code);
        assertThat(failure.code()).isEqualTo(expected);
        assertThat(failure.retryable()).isEqualTo(retryable);
        if (status==503) assertThat(failure.status()).isEqualTo(502);
    }

    @Test void retainConfirmedFailureAtBudgetLimit() throws Exception {
        var result=json.readValue("""
            {"found":true,"input":{"nums":[1,2],"target":2},"expected":1,"actual":null,
             "failureVerdict":"TIME_LIMIT","failureSignature":"TIME_LIMIT:ordinary-run",
             "confirmations":2,"candidatesTried":4,"shrink":{"beforeSize":4,"afterSize":2,"attempts":3,"metric":"length"},
             "stopReason":"BUDGET_REACHED"}
            """,ObjectNode.class);
        assertThat(Counterexamples.validateResult(result)).isEqualTo("TIME_LIMIT");
        assertThatThrownBy(() -> Counterexamples.validateResult(result.put("confirmations",1)))
                .isInstanceOf(ApiException.class);
        result.put("found",false).put("confirmations",0).putNull("input").putNull("expected")
                .putNull("failureVerdict").putNull("failureSignature");
        result.putObject("shrink").putNull("beforeSize").putNull("afterSize").put("attempts",0).put("metric","length");
        assertThat(Counterexamples.validateResult(result)).isEqualTo("INCOMPLETE");
    }

    @Test void diagnosticsNeverBecomeCounterexamples() {
        var result=json.createObjectNode();
        result.putArray("diagnostics").addObject().put("source","Solution.java").put("severity","ERROR")
                .put("code","compile").put("message","syntax").put("line",1).putNull("column");
        assertThat(Counterexamples.validateResult(result)).isEqualTo("COMPILE_ERROR");
        assertThatThrownBy(() -> Counterexamples.validateResult(result.put("found",true))).isInstanceOf(ApiException.class);
    }

    @Test void enforcePublishedArrayGroups() throws Exception {
        var schema=json.readTree("""
            {"properties":{"weights":{"type":"array"},"values":{"type":"array"}}}
            """);
        var def=new ExerciseDefinition("背包","背包",null,schema,null,null,true,null);
        var metadata=json.createObjectNode();
        metadata.putArray("equalLength").addArray().add("weights").add("values");
        var p=new Problem("knapsack-01",1,1,def,metadata,null,null);
        var input=json.createObjectNode();
        input.putArray("weights");
        input.putArray("values");
        p.domain(input);
        input.withArray("weights").add(2).add(3);
        input.withArray("values").add(3);
        assertThatThrownBy(() -> p.domain(input)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo("INPUT_INVALID"));
        input.withArray("values").add(5);
        p.domain(input);
        metadata.withArray("equalLength").addArray().add("weights").add("bad");
        assertThatThrownBy(() -> p.domain(input)).isInstanceOf(IllegalStateException.class);
    }
}
