package cn.edu.smartcoding.backend;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.runner.RunResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class RunResultsTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private ObjectNode node(String raw) throws Exception { return mapper.readValue(raw,ObjectNode.class); }

    @Test void singleRunAndCompileFailureDoNotCountAsPassingTests() throws Exception {
        var job=node("""
            {"mode":"RUN","inputRef":"i1","entrySpec":{"mode":"JAVA_METHOD"}}
            """);
        var response=node("""
            {"executionStatus":"COMPLETED","verdict":"NOT_APPLICABLE",
             "result":{"diagnostics":[],"run":{"inputRef":"i1","returnValue":3,"stdout":"","stderr":"","durationMs":1}}}
            """);
        var data=RunResults.map(job,response);
        assertThat(data.at("/cases/0/actual/value").asInt()).isEqualTo(3);
        assertThat(data.path("validationBasis").asText()).isEqualTo("OBSERVATION");
        assertThat(data.at("/summary/passed").asInt()).isZero();
        response.put("executionStatus","COMPILE_ERROR").put("verdict","COMPILE_ERROR");
        response.putObject("result").putArray("diagnostics");
        var failed=RunResults.map(job,response);
        assertThat(failed.at("/summary/executed").asInt()).isZero();
        assertThat(failed.at("/summary/total").asInt()).isOne();
        assertThat(failed.get("verdict").asText()).isEqualTo("COMPILE_ERROR");
    }

    @Test void countsObservationSeparatelyAndRejectsContradictoryOrInflatedVerdicts() throws Exception {
        var job=node("""
            {"mode":"TEST","testScope":"USER_TESTS","testSuite":{"cases":[
              {"caseId":"a","inputRef":"in-a","visibility":"PUBLIC","comparisonEligible":true,"expected":"x",
               "expectedProvided":true,"expectedSource":"USER","verificationStatus":"USER_CONFIRMED",
               "comparator":{"type":"EXACT_TEXT","ignoreOneFinalNewline":true}},
              {"caseId":"b","inputRef":"in-b","visibility":"PUBLIC","comparisonEligible":false,"expected":null,
               "expectedProvided":false,"expectedSource":null,"verificationStatus":"UNVERIFIED"}]}}
            """);
        var response=node("""
            {"executionStatus":"COMPLETED","verdict":"PASSED_USER_TESTS","result":{"diagnostics":[],
              "tests":{"scope":"USER_TESTS","total":2,"executed":2,"comparisonTotal":1,"compared":1,
              "passed":1,"matched":1,"observationTotal":1,"complete":true,"durationMs":1,"stdout":"","stderr":""}}}
            """);
        var tests=(ObjectNode)response.at("/result/tests");
        var cases=tests.putArray("caseResults");
        for (var c : job.at("/testSuite/cases")) {
            var row=(ObjectNode)c.deepCopy();
            row.put("executionStatus","COMPLETED").putNull("matched");
            row.putObject("actual").put("executionStatus","COMPLETED").put("value","x\r\n").put("stderr","");
            cases.add(row);
        }
        var first=(ObjectNode)cases.get(0);
        first.put("matched",true);
        var data=RunResults.map(job,response);
        assertThat(data.at("/summary/passed").asInt()).isOne();
        assertThat(data.at("/cases/1/matched").isNull()).isTrue();
        response.put("verdict","PASSED_TESTS");
        assertThatThrownBy(() -> RunResults.map(job,response)).isInstanceOf(ApiException.class);
        response.put("verdict","PASSED_USER_TESTS");
        ((ObjectNode)first.get("actual")).put("value","x\n\n");
        assertThatThrownBy(() -> RunResults.map(job,response)).isInstanceOf(ApiException.class);
        response.put("verdict","EXPECTED_MISMATCH");
        first.put("matched",false);
        tests.put("matched",0).put("passed",0);
        assertThat(RunResults.map(job,response).at("/cases/0/verdict").asText()).isEqualTo("EXPECTED_MISMATCH");
        tests.put("complete",false).put("executed",1);
        cases.remove(1);
        response.put("verdict","INCOMPLETE");
        assertThat(RunResults.map(job,response).get("verdict").asText()).isEqualTo("INCOMPLETE");
    }
}
