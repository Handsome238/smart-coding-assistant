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

    public Counterexamples(WorkspaceStore store, Contexts contexts, CodeService codes, TaskEngine engine,
                           List<CounterexampleStrategy> strategies, AppProperties config, RunnerClient runner) {
        this.store=store; this.contexts=contexts; this.codes=codes; this.engine=engine;
        this.strategies=strategies; this.config=config; this.runner=runner;
    }
    public Optional<CounterexampleStrategy> strategy(ProblemCatalog.Problem p) {
        if (p==null || !runner.available() || !"REVIEWED".equals(p.metadata().at("/oracle/oracleStatus").asText())
                || !"REVIEWED_REFERENCE".equals(p.metadata().at("/oracle/oracleType").asText())) return Optional.empty();
        return strategies.stream().filter(s -> s.name().equals(p.metadata().path("strategySet").asText()) && s.supports(p)).findFirst();
    }
    public boolean available() { return runner.available() && !strategies.isEmpty(); }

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
                    fields(data,"found input expected actual failureVerdict failureSignature confirmations candidatesTried shrink stopReason","inputRef seed oracle inputDomain");
                    if (!data.path("found").isBoolean()) throw RunnerClient.unavailable();
                    boolean found=data.get("found").asBoolean();
                    if (found && (number(data,"confirmations",2)<2 || !data.hasNonNull("expected") ||
                            !Set.of("WRONG_ANSWER","RUNTIME_ERROR","TIME_LIMIT","OUTPUT_LIMIT","MEMORY_LIMIT").contains(str(data,"failureVerdict"))
                            || !"FOUND".equals(str(data,"stopReason")))) throw RunnerClient.unavailable();
                    if (!found && (data.hasNonNull("input") || data.hasNonNull("expected") || data.hasNonNull("actual")
                            || data.hasNonNull("failureVerdict") || !Set.of("EXHAUSTED","BUDGET_REACHED").contains(str(data,"stopReason"))))
                        throw RunnerClient.unavailable();
                    data.put("seed",seed).putNull("inputRef");
                    data.set("oracle",problem.metadata().get("oracle"));
                    data.set("inputDomain",problem.metadata().get("inputDomain"));
                    String ev=uid("ev");
                    var evidence=select(sub,CONTEXT+" submissionId codeHash").put("taskId",task).put("evidenceId",ev)
                            .put("toolName","searchCounterexample").put("toolStatus","SUCCESS").put("truncated",false)
                            .put("durationMs",(System.nanoTime()-start)/1000000).putNull("error")
                            .put("verdict",found ? str(data,"failureVerdict") : "INCOMPLETE").putNull("runnerVersion");
                    evidence.set("data",data);
                    return new TaskEngine.Product("EVIDENCE",ev,() -> {
                        if (found) data.set("inputRef",codes.input(user,sub,data.get("input"),"COUNTEREXAMPLE").get("inputRef"));
                        store.insert(user,"evidence",ev,key,"COUNTEREXAMPLE",evidence);
                    });
                }
            });
        }));
    }
}
