package cn.edu.smartcoding.backend.runner;

import cn.edu.smartcoding.backend.exercise.*;
import cn.edu.smartcoding.backend.problem.ProblemCatalog.Problem;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArraySearchTest {
    final ObjectMapper json=new ObjectMapper();
    final RunnerClient runner=mock(RunnerClient.class);
    final ArraySearch strategy=new ArraySearch(runner,mock(ExerciseTestCaseValidator.class),json,"java-21-r1");
    final AtomicInteger calls=new AtomicInteger();

    private Problem fixture(String id) throws Exception {
        var path=Path.of("scripts/generated",id,"payload.json");
        if (!Files.exists(path)) path=Path.of("..").resolve(path);
        var payload=json.readTree(Files.readAllBytes(path));
        var def=(ObjectNode)payload.get("definition_json");
        def.put("constraintsConfirmed",true);
        var meta=(ObjectNode)payload.get("metadata_json");
        meta.put("strategySet","array-v1");
        meta.putObject("oracle").put("oracleVersion",1).put("oracleType","REVIEWED_REFERENCE").put("oracleStatus","REVIEWED");
        meta.putObject("inputDomain").put("sourceType","CURATED").put("resourceId",id).put("resourceVersion",1);
        return new Problem(id,1,1,json.treeToValue(def,ExerciseDefinition.class),meta,(ArrayNode)payload.get("suite_json"),
                (ObjectNode)payload.get("reference_json"));
    }

    private ObjectNode search(Problem p,String program) throws Exception {
        var sub=json.createObjectNode().put("source",program).put("language","java").put("submissionId","s")
                .put("sourceType","CURATED").put("problemId",p.id()).put("problemVersion",1).put("testVersion",1)
                .putNull("exerciseId").putNull("exerciseVersion").put("codeHash","fixture");
        sub.set("entrySpec",json.valueToTree(p.definition().entrySpec()));
        doAnswer(invocation->{
            ObjectNode job=invocation.getArgument(0);
            var input=job.get("input");
            int expected=Integer.MIN_VALUE;
            if (p.id().equals("P004")) {
                expected=-1;
                for (int i=0;i<input.get("nums").size();i++)
                    if (input.get("nums").get(i).equals(input.get("target"))) { expected=i; break; }
            } else for (var v:input.get("nums")) expected=Math.max(v.asInt(),expected);
            boolean student=program.equals(job.get("sourceCode").asText());
            int value=expected;
            if (student && (program.equals("wrong") || calls.getAndIncrement()%2==0)) value++;
            var response=json.createObjectNode().put("verdict","NOT_APPLICABLE").put("executionStatus","COMPLETED");
            var result=response.putObject("result");
            result.putArray("diagnostics");
            result.putObject("run").put("inputRef",job.get("inputRef").asText()).put("stdout","").put("stderr","")
                    .put("durationMs",1).put("returnValue",value).put("outputTruncated",false);
            return response;
        }).when(runner).execute(any(),any());
        return strategy.search(p,sub,"task","99",Instant.now().plusSeconds(30));
    }
    @Test void twoDomainsRequireReproductionAndAllowReduction() throws Exception {
        for (String id:new String[]{"P001","P004"}) {
            var p=fixture(id);
            var data=search(p,"wrong");
            assertThat(Counterexamples.validateResult(data)).isEqualTo("WRONG_ANSWER");
            assertThat(data.get("confirmations").asInt()).isEqualTo(2);
            assertThat(data.at("/shrink/afterSize").asInt()).isOne();
            ((ObjectNode)p.metadata().get("oracle")).put("oracleStatus","DRAFT");
            assertThat(strategy.supports(p)).isFalse();
        }
    }
    @Test void aFlakyFailureIsNotACounterexample() throws Exception {
        var data=search(fixture("P001"),"flaky");
        assertThat(Counterexamples.validateResult(data)).isEqualTo("INCOMPLETE");
        assertThat(data.path("found").asBoolean()).isFalse();
    }
}
