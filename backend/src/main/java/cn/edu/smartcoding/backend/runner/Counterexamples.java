package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.problem.ProblemCatalog;
import cn.edu.smartcoding.backend.submission.*;
import cn.edu.smartcoding.backend.task.TaskEngine;
import java.util.*;
import java.time.Instant;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;

@RestController
public class Counterexamples {
    private final WorkspaceStore store;
    private final Contexts contexts;
    private final CodeService codes;
    private final TaskEngine engine;
    private final List<CounterexampleStrategy> strategies;
    private final AppProperties config;
    private final RunnerClient runner;
    private final ProblemCatalog catalog;
    private final String version;

    public Counterexamples(WorkspaceStore store, Contexts contexts, CodeService codes, TaskEngine engine,
                           List<CounterexampleStrategy> strategies, AppProperties config, RunnerClient runner,
                           ProblemCatalog catalog, @org.springframework.beans.factory.annotation.Value("${app.runner.version:java-21-r1}") String version) {
        this.catalog=catalog;
        this.version=version;
        this.store=store; this.contexts=contexts; this.codes=codes; this.engine=engine;
        this.strategies=strategies; this.config=config; this.runner=runner;
    }
    public Optional<CounterexampleStrategy> strategy(ProblemCatalog.Problem p) {
        if (p==null || !runner.available() || !"REVIEWED".equals(p.metadata().at("/oracle/oracleStatus").asText())
                || !"REVIEWED_REFERENCE".equals(p.metadata().at("/oracle/oracleType").asText())) return Optional.empty();
        return strategies.stream().filter(s -> s.name().equals(p.metadata().path("strategySet").asText()) && s.supports(p)).findFirst();
    }
    public boolean available() {
        return runner.available() && !strategies.isEmpty() &&
                catalog.published().stream().anyMatch(key -> strategy(catalog.read(key,null)).isPresent());
    }

    @PostMapping("/api/submissions/{key}/counterexamples")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ApiResponse<ObjectNode> search(@PathVariable String key,@RequestBody ObjectNode body,HttpServletRequest req) {
        fields(body,"","strategySet seed");
        String user=owner(req);
        return ok(req,store.post(req,body,() -> {
            var sub=store.get(user,"submission",key);
            if ("FREE_CODE".equals(str(sub,"sourceType"))) throw unsupported();
            var problem=contexts.resolve(user,sub).problem();
            var strategy=strategy(problem).orElseThrow(() -> new ApiException(409,"ORACLE_UNAVAILABLE","没有已审核且可用的反例策略"));
            if (body.has("strategySet") && !strategy.name().equals(str(body,"strategySet"))) throw unsupported();
            String seed=body.has("seed") ? str(body,"seed") : Long.toUnsignedString(new java.security.SecureRandom().nextLong());
            if (!seed.matches("[0-9]{1,20}")) throw bad("seed");
            try { Long.parseUnsignedLong(seed); } catch (NumberFormatException e) { throw bad("seed"); }
            String task=uid("t");
            var deadline=store.now().plusMillis(config.limits().searchMs());
            return engine.enqueue(user,sub,task,"COUNTEREXAMPLE",null,deadline,new TaskEngine.Work() {
                public boolean cleanup() { return strategy.cancel(task); }
                public TaskEngine.Product run(Instant end) throws Exception {
                    long start=System.nanoTime();
                    var data=strategy.search(problem,sub.deepCopy(),task,seed,end);
                    String verdict=validateResult(data);
                    boolean found=data.path("found").asBoolean();
                    if (!"COMPILE_ERROR".equals(verdict)) {
                        data.put("seed",seed).putNull("inputRef");
                        data.set("oracle",problem.metadata().get("oracle"));
                        data.set("inputDomain",problem.metadata().get("inputDomain"));
                    }
                    String ev=uid("ev");
                    var evidence=select(sub,CONTEXT+" submissionId codeHash").put("taskId",task).put("evidenceId",ev)
                            .put("toolName","searchCounterexample").put("toolStatus","SUCCESS").put("truncated",false)
                            .put("durationMs",(System.nanoTime()-start)/1000000).putNull("error")
                            .put("verdict",verdict).put("runnerVersion",version);
                    evidence.set("data",data);
                    var audit=select(sub,CONTEXT+" submissionId codeHash").put("taskId",task).put("seed",seed)
                            .put("strategySet",strategy.name()).put("comparator","EXACT_JSON").put("evidenceId",ev)
                            .put("runnerVersion",version);
                    audit.setAll(select(data,"candidatesTried confirmations shrink stopReason"));
                    return new TaskEngine.Product("EVIDENCE",ev,() -> {
                        if (found) data.set("inputRef",codes.input(user,sub,data.get("input"),"COUNTEREXAMPLE").get("inputRef"));
                        store.insert(user,"evidence",ev,key,"COUNTEREXAMPLE",evidence);
                        store.insert(user,"tool_call",uid("call"),task,"COUNTEREXAMPLE",audit);
                    });
                }
            });
        }));
    }

    static String validateResult(ObjectNode data) {
        try {
            if (data.has("diagnostics")) {
                fields(data,"diagnostics","");
                var diagnostics=data.get("diagnostics");
                if (!diagnostics.isArray() || diagnostics.isEmpty()) throw RunnerClient.unavailable();
                boolean error=false;
                for (var row : diagnostics) {
                    fields(row,"source severity message code line column","");
                    if (!Set.of("Solution.java","Main.java").contains(str(row,"source"))
                            || !Set.of("ERROR","WARNING").contains(str(row,"severity"))) throw RunnerClient.unavailable();
                    error |= "ERROR".equals(str(row,"severity"));
                    str(row,"message");
                    str(row,"code");
                    for (String key : List.of("line","column")) if (row.hasNonNull(key)) number(row,key,1);
                }
                if (!error) throw RunnerClient.unavailable();
                return "COMPILE_ERROR";
            }
            fields(data,"found input expected actual failureVerdict failureSignature confirmations candidatesTried shrink stopReason",
                    "inputRef seed oracle inputDomain");
            if (!data.path("found").isBoolean()) throw RunnerClient.unavailable();
            String reason=str(data,"stopReason");
            long confirmations=number(data,"confirmations",0);
            number(data,"candidatesTried",0);
            if (data.get("found").asBoolean()) {
                String verdict=str(data,"failureVerdict");
                if (confirmations<2 || !data.path("input").isObject() || !data.hasNonNull("expected")
                        || str(data,"failureSignature").isBlank()
                        || !Set.of("WRONG_ANSWER","RUNTIME_ERROR","TIME_LIMIT","OUTPUT_LIMIT","MEMORY_LIMIT").contains(verdict)
                        || !Set.of("FOUND","BUDGET_REACHED").contains(reason)) throw RunnerClient.unavailable();
                return verdict;
            }
            if (confirmations!=0 || data.hasNonNull("input") || data.hasNonNull("expected") || data.hasNonNull("actual")
                    || data.hasNonNull("failureVerdict") || data.hasNonNull("failureSignature")
                    || !Set.of("EXHAUSTED","BUDGET_REACHED").contains(reason)) throw RunnerClient.unavailable();
            return "INCOMPLETE";
        } catch (ApiException invalid) {
            throw RunnerClient.unavailable();
        }
    }
}
