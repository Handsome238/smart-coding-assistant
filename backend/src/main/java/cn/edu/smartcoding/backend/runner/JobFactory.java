package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.submission.*;
import cn.edu.smartcoding.backend.exercise.*;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JobFactory {
    private final WorkspaceStore store;
    private final Contexts contexts;
    private final CodeService codes;
    private final AppProperties config;
    private final ObjectMapper mapper;
    private final ExerciseTestCaseValidator validator;
    private final String version;
    public JobFactory(WorkspaceStore store, Contexts contexts, CodeService codes, AppProperties config,
                      ObjectMapper mapper, ExerciseTestCaseValidator validator,
                      @Value("${app.runner.version:java-21-r1}") String version) {
        this.store = store;
        this.contexts = contexts;
        this.codes = codes;
        this.config = config;
        this.mapper = mapper;
        this.validator = validator;
        this.version = version;
    }

    public ObjectNode build(String user, ObjectNode sub, String task, String scope, String inputRef, Instant deadline) {
        if ("EXPLAIN_ONLY".equals(sub.at("/entrySpec/mode").asText())) throw unsupported();
        String mode = switch(scope) {
            case "COMPILE", "TRACE" -> scope;
            case "CUSTOM" -> "RUN";
            case "USER_TESTS","ALL","SAMPLE" -> "TEST";
            default -> throw bad("scope");
        };
        var job = select(sub,CONTEXT+" submissionId codeHash language entrySpec")
                .put("jobId",uid("job")).put("attemptId","attempt-1").put("taskId",task)
                .put("mode",mode).put("sourceCode",str(sub,"source")).put("runnerVersion",version)
                .put("resourceProfile","TRACE".equals(mode) ? "TRACE" : "NORMAL")
                .put("deadlineAt",deadline.toString()).putNull("traceOptions").putNull("testSuite").putNull("testScope")
                .putNull("input").put("inputRef",inputRef);
        if ("RUN".equals(mode) || "TRACE".equals(mode)) {
            var input = store.get(user,"input",inputRef);
            if (!Contexts.same(sub,input) || !sub.get("submissionId").equals(input.get("submissionId"))) throw mismatch();
            job.set("input",input.get("value"));
            if ("TRACE".equals(mode)) job.putObject("traceOptions").put("traceId",uid("tr"))
                    .put("maxEvents",config.limits().traceEvents()).put("maxArrayElements",200).put("maxStackDepth",32);
        } else if (inputRef!=null) throw bad("inputRef");
        if ("TEST".equals(mode)) {
            job.put("testScope",scope);
            job.set("testSuite",suite(user,sub,scope));
        }
        if (job.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>4194304)
            throw new ApiException(413,"PAYLOAD_TOO_LARGE","执行快照超过上限");
        return job;
    }
    private ObjectNode suite(String user, ObjectNode sub, String scope) {
        var binding = contexts.resolve(user,sub);
        boolean curated = binding.problem()!=null;
        if (binding.definition()==null || curated == scope.equals("USER_TESTS")) throw unsupported();
        var def = binding.definition();
        // Preview imports have no verified answers and must never produce a reviewed verdict.
        if (curated && !Boolean.TRUE.equals(def.constraintsConfirmed())) throw unsupported();
        var suite = context(sub).put("suiteId",uid("suite"));
        suite.set("inputSchema",def.inputSchema());
        suite.set("outputSchema",def.outputSchema());
        var cases = suite.putArray("cases");
        Set<String> ids = new HashSet<>();
        int comparable = 0;
        for (var row : binding.cases()) {
            boolean hidden = curated && "HIDDEN".equals(str(row,"visibility"));
            if (curated && !hidden && !"PUBLIC".equals(str(row,"visibility"))) throw bad("visibility");
            if (hidden && scope.equals("SAMPLE")) continue;
            var c = select(row,"caseId input expectedProvided expected expectedSource verificationStatus comparisonEligible comparator");
            if (!ids.add(id(str(c,"caseId")))) throw bad("caseId");
            if (curated) {
                binding.problem().domain(c.path("input"));
                var comparator = mapper.convertValue(c.get("comparator"),ExerciseTestCases.Comparator.class);
                validator.validate(def,List.of(new ExerciseTestCases.Write(null,c.get("input"),true,c.get("expected"),
                        comparator,true,null)),List.of());
                c.put("expectedSource","REVIEWED_REFERENCE").put("verificationStatus","REVIEWED")
                        .put("expectedProvided",true).put("comparisonEligible",true);
            }
            if (c.path("comparisonEligible").asBoolean()) comparable++;
            c.put("visibility",hidden ? "HIDDEN" : "PUBLIC").putNull("inputRef");
            if (!hidden) c.set("inputRef",codes.register(user,sub,c.get("input"),curated ? "SAMPLE" : "USER_CASE").get("inputRef"));
            cases.add(c);
        }
        if (comparable==0) throw new ApiException(409,"NO_COMPARABLE_CASES","请先确认至少一项期望输出");
        return suite;
    }
}
