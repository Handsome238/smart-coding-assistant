package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.exercise.ExerciseTestCaseValidator;
import cn.edu.smartcoding.backend.problem.ProblemCatalog.Problem;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Bounded search over reviewed array problems. No reference runs in the backend JVM. */
@Component
final class ArraySearch implements CounterexampleStrategy {
    private final RunnerClient client;
    private final ExerciseTestCaseValidator validator;
    private final ObjectMapper json;
    private final String version;
    private final ConcurrentHashMap<String,String> active=new ConcurrentHashMap<>();

    ArraySearch(RunnerClient client,ExerciseTestCaseValidator validator,ObjectMapper json,
                @Value("${app.runner.version:java-21-r1}") String version) {
        this.client=client;
        this.validator=validator;
        this.json=json;
        this.version=version;
    }
    public String name() { return "array-v1"; }
    public boolean supports(Problem p) {
        var meta=p.metadata();
        var input=meta.path("inputDomain");
        var entry=p.definition().entrySpec();
        boolean strictSearch="binary-search-01".equals(p.id()) && "search".equals(entry.methodName())
                && "JAVA_METHOD".equals(entry.mode()) && "Solution".equals(entry.className())
                && "nums".equals(meta.at("/strictlyIncreasing/0").asText())
                && entry.parameters().size()==2 && "nums".equals(entry.parameters().getFirst().name())
                && "int[]".equals(entry.parameters().getFirst().type())
                && "target".equals(entry.parameters().getLast().name()) && "int".equals(entry.parameters().getLast().type());
        boolean solve=Set.of("P001","P004").contains(p.id()) && "solve".equals(entry.methodName());
        return (solve || strictSearch) && Boolean.TRUE.equals(p.definition().constraintsConfirmed())
                && "REVIEWED".equals(meta.at("/oracle/oracleStatus").asText())
                && "REVIEWED_REFERENCE".equals(meta.at("/oracle/oracleType").asText())
                && name().equals(meta.path("strategySet").asText())
                && p.reference().path("source").isTextual() && !p.reference().get("source").asText().isBlank()
                && "int".equals(entry.returnType())
                && "CURATED".equals(input.path("sourceType").asText()) && p.id().equals(input.path("resourceId").asText())
                && p.version()==input.path("resourceVersion").asLong()
                && p.version()==meta.at("/oracle/oracleVersion").asLong();
    }
    public boolean cancel(String task) {
        String id=active.remove(task);
        return id==null || client.cancel(id);
    }
    private ObjectNode execute(ObjectNode sub,String task,ObjectNode input,String source,Instant end) throws Exception {
        String id=uid("job");
        var job=select(sub,CONTEXT+" submissionId codeHash language entrySpec")
                .put("jobId",id).put("attemptId","attempt-1").put("taskId",task)
                .put("mode","RUN").put("runnerVersion",version).put("resourceProfile","NORMAL")
                .put("deadlineAt",end.toString()).putNull("traceOptions").putNull("testSuite").putNull("testScope")
                .put("sourceCode",source).put("inputRef",uid("probe"));
        job.set("input",input);
        if (!source.equals(sub.get("source").asText())) {
            job.put("submissionId",uid("ref")).put("codeHash",HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8))));
        }
        active.put(task,id);
        try {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            return RunResults.map(job,client.execute(job,end));
        } catch (RunnerClient.RejectedJob failure) {
            throw failure;
        } catch (Exception e) {
            if (active.remove(task,id)) client.cancel(id);
            throw e;
        } finally { active.remove(task,id); }
    }

    private ObjectNode candidate(int[] nums,Integer target) {
        var input=json.createObjectNode();
        input.set("nums",json.valueToTree(nums));
        if (target!=null) input.put("target",target);
        return input;
    }
    private List<ObjectNode> candidates(Problem p,String seed) {
        var rng=new SplittableRandom(Long.parseUnsignedLong(seed));
        int x=rng.nextInt(-8,-2);
        if (p.id().equals("P001")) return List.of(candidate(new int[]{x-1,x,x-2},null),
                candidate(new int[]{1,2,7},null),candidate(new int[]{0},null),candidate(new int[]{4,1},null));
        if (p.id().equals("binary-search-01")) {
            // Vary the interval length without introducing duplicate keys.
            int[] interval=rng.nextBoolean() ? new int[]{x,x+2} : new int[]{x,x+2,x+4};
            return List.of(candidate(interval,x+1),candidate(new int[]{},x),
                    candidate(new int[]{x},x),candidate(new int[]{x,x+2},x+2));
        }
        return List.of(candidate(new int[]{x,x,x},x),candidate(new int[]{1,3},3),
                candidate(new int[]{x},x+1),candidate(new int[]{1,3,5},2));
    }
    private record Failure(String verdict,JsonNode expected,JsonNode actual,ObjectNode diagnostics) {}
    private Failure check(Problem p,ObjectNode sub,String task,ObjectNode input,Instant end) throws Exception {
        validator.checkInput(p.definition().entrySpec(),p.definition(),input);
        p.domain(input);
        String source=str(sub,"source");
        var first=execute(sub,task,input,source,end);
        if ("COMPILE_ERROR".equals(str(first,"verdict"))) return new Failure(null,null,null,select(first,"diagnostics"));
        var reference=execute(sub,task,input,str(p.reference(),"source"),end);
        if (!"COMPLETED".equals(str(reference,"executionStatus")) || !reference.at("/cases/0/actual/value").isInt())
            throw RunnerClient.unavailable();
        var expected=reference.at("/cases/0/actual/value");
        var actual=first.at("/cases/0/actual");
        String verdict=str(first,"verdict");
        if ("NOT_APPLICABLE".equals(verdict)) {
            if (expected.equals(actual.path("value"))) return null;
            verdict="WRONG_ANSWER";
        }
        var repeat=execute(sub,task,input,source,end);
        var again=repeat.at("/cases/0/actual");
        if (!actual.path("executionStatus").equals(again.path("executionStatus"))
                || !actual.path("value").equals(again.path("value"))
                || !actual.path("stderr").equals(again.path("stderr"))) return null;
        return new Failure(verdict,expected,actual,null);
    }
    public ObjectNode search(Problem p,ObjectNode sub,String task,String seed,Instant deadline) throws Exception {
        if (!supports(p)) throw unsupported();
        var data=json.createObjectNode().put("found",false).putNull("input").putNull("actual").putNull("expected")
                .putNull("failureVerdict").putNull("failureSignature").put("confirmations",0)
                .put("candidatesTried",0).put("stopReason","EXHAUSTED");
        var shrink=data.putObject("shrink").putNull("beforeSize").putNull("afterSize").put("attempts",0).put("metric","arrayLength");
        int tried=0,attempts=0;
        var end=deadline.minusMillis(1200);
        try {
            for (var item:candidates(p,seed)) {
                if (!Instant.now().isBefore(end)) return data.put("stopReason","BUDGET_REACHED");
                data.put("candidatesTried",++tried);
                var failure=check(p,sub,task,item,end);
                if (failure==null) continue;
                if (failure.diagnostics()!=null) return failure.diagnostics();
                shrink.put("beforeSize",item.path("nums").size());
                data.put("found",true).put("confirmations",2).put("failureVerdict",failure.verdict())
                        .put("failureSignature",failure.verdict()+":ordinary-run").put("stopReason","FOUND");
                while (true) {
                    data.set("input",item);
                    data.set("actual",failure.actual());
                    data.set("expected",failure.expected());
                    int length=item.path("nums").size();
                    shrink.put("afterSize",length);
                    if (length==1) return data;
                    if (!Instant.now().isBefore(end)) return data.put("stopReason","BUDGET_REACHED");
                    var smaller=item.deepCopy();
                    ((ArrayNode)smaller.get("nums")).remove(length-1);
                    shrink.put("attempts",++attempts);
                    data.put("candidatesTried",++tried);
                    var next=check(p,sub,task,smaller,end);
                    if (next==null || !failure.verdict().equals(next.verdict())) return data;
                    item=smaller;
                    failure=next;
                }
            }
            return data;
        } catch (Exception failure) {
            if (Thread.currentThread().isInterrupted() || failure instanceof InterruptedException || Instant.now().isBefore(end))
                throw failure;
            return data.put("stopReason","BUDGET_REACHED");
        }
    }
}
