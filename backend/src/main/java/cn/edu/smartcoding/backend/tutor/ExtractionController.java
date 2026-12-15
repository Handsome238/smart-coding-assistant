package cn.edu.smartcoding.backend.tutor;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.exercise.*;
import cn.edu.smartcoding.backend.task.TaskEngine;
import cn.edu.smartcoding.backend.config.AppProperties;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ExtractionController {
    private static final String RULES = """
        只返回 JSON 对象，键为 proposedDefinition、fieldSources、ambiguities、testSuggestions。
        proposedDefinition 必有 title,statement,entrySpec,inputSchema,outputSchema,constraints(字符串数组),
        constraintsConfirmed=false,constraintSchema=null。entrySpec 必有 mode,className,methodName,parameters,returnType。
        JAVA_MAIN 固定 Main.main(String[] args):void，输入字段 stdin，输出字符串。
        JAVA_METHOD 固定 Solution 的静态方法，parameters 为 [{name,type}]，只允许 int,long,boolean,String,int[],long[],String[]。
        inputSchema 必须为 type=object，properties 按参数定义，required 列出全部字段，additionalProperties=false。
        int 为 integer，long 为 string 且 pattern 为 ^-?(0|[1-9][0-9]*)$，数组用 array 和 items，输出用值 schema。
        fieldSources 是 [{field,origin,quote}]，origin 为 USER_TEXT（逐字引用）或 MODEL_INFERRED（quote=null）。
        ambiguities 是 [{field,question}]。testSuggestions 是 [{input,expectedProvided,expected}]，未知期望用 false 和 null。
        """;
    private final ExerciseService exercises;
    private final ExerciseDefinitionValidator definitions;
    private final ExerciseTestCaseValidator tests;
    private final WorkspaceStore store;
    private final ModelCalls model;
    private final TaskEngine engine;
    private final ObjectMapper mapper;
    private final AppProperties props;
    public ExtractionController(ExerciseService exercises, ExerciseDefinitionValidator definitions, ExerciseTestCaseValidator tests,
                                WorkspaceStore store, ModelCalls model, TaskEngine engine, ObjectMapper mapper, AppProperties props) {
        this.exercises=exercises; this.definitions=definitions; this.tests=tests; this.store=store;
        this.model=model; this.engine=engine; this.mapper=mapper; this.props=props;
    }
    @GetMapping("/exercises/{key}/extractions")
    ApiResponse<ObjectNode> discover(@PathVariable String key,HttpServletRequest req) {
        query(req,"draftRevision");
        String user=owner(req);
        long revision=decimal(req.getParameter("draftRevision"),"draftRevision");
        if (revision<1) throw bad("draftRevision");
        if (exercises.draft(user,key).draftRevision()!=revision)
            throw new ApiException(409,"VERSION_CONFLICT","请重新读取题面");
        return ok(req,store.extractionState(user,key,revision));
    }

    @PostMapping("/exercises/{key}/extractions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ApiResponse<ObjectNode> start(@PathVariable String key,@RequestBody ObjectNode body,HttpServletRequest req) {
        fields(body,"draftRevision","");
        String user=owner(req);
        return ok(req,store.post(req,body,() -> {
            var draft=exercises.draft(user,key);
            if (draft.draftRevision()!=number(body,"draftRevision",1)) throw new ApiException(409,"VERSION_CONFLICT","请重新读取题面");
            if (!model.available()) throw SpringModelGateway.unavailable();
            var source=mapper.createObjectNode().put("exerciseId",key).put("sourceType","CUSTOM")
                    .putNull("problemId").putNull("problemVersion").putNull("exerciseVersion").putNull("testVersion")
                    .putNull("submissionId").putNull("codeHash").put("sourceDraftRevision",draft.draftRevision());
            var prompt=mapper.createObjectNode().put("title",draft.title()).put("statement",draft.rawStatement());
            var task=uid("t");
            return engine.enqueue(user,source,task,"EXERCISE_EXTRACT",null,store.now().plusMillis(props.limits().tutorMs()),deadline -> {
                String resultKey=uid("ext");
                for (int attempt=0;attempt<2;attempt++) {
                    try {
                        var result=model.ask(user,task,"extract",RULES+(attempt==0 ? "" : "上一轮格式不合法，请严格按结构重写。"),prompt,deadline);
                        validate(result,draft);
                        result.put("extractionId",resultKey).put("exerciseId",key).put("sourceDraftRevision",draft.draftRevision())
                                .put("createdAt",store.now().toString());
                        return new TaskEngine.Product("EXERCISE_EXTRACTION",resultKey,
                                () -> store.insert(user,"extraction",resultKey,key,null,result));
                    } catch (ApiException | IllegalArgumentException ex) {
                        if (ex instanceof ApiException api && "MODEL_UNAVAILABLE".equals(api.code())) throw api;
                    }
                }
                throw ModelCalls.invalid();
            });
        }));
    }
    private void validate(ObjectNode result,ExerciseDtos.Draft draft) {
        fields(result,"proposedDefinition fieldSources ambiguities testSuggestions","");
        if (!(result.get("proposedDefinition") instanceof ObjectNode candidate)) throw ModelCalls.invalid();
        candidate.put("constraintsConfirmed",false).putNull("constraintSchema");
        var def=mapper.convertValue(candidate,ExerciseDefinition.class);
        definitions.validate(def);
        for (String k : List.of("fieldSources","ambiguities","testSuggestions"))
            if (!result.get(k).isArray()) throw ModelCalls.invalid();
        for (var row : result.get("fieldSources")) {
            fields(row,"field origin quote","");
            str(row,"field");
            if ("USER_TEXT".equals(str(row,"origin"))) {
                String quote=str(row,"quote");
                if (quote.isBlank() || !draft.rawStatement().contains(quote)) throw ModelCalls.invalid();
            } else if (!"MODEL_INFERRED".equals(str(row,"origin")) || row.hasNonNull("quote")) throw ModelCalls.invalid();
        }
        for (var item : result.get("ambiguities")) {
            fields(item,"field question","");
            str(item,"field"); str(item,"question");
        }
        boolean main="JAVA_MAIN".equals(def.entrySpec().mode());
        var cmp=new ExerciseTestCases.Comparator(main ? "EXACT_TEXT" : "EXACT_JSON",main);
        if (result.get("testSuggestions").size()>props.limits().userCases()) throw ModelCalls.invalid();
        for (var item : result.get("testSuggestions")) {
            fields(item,"input expectedProvided expected","");
            if (!item.get("expectedProvided").isBoolean()) throw ModelCalls.invalid();
            boolean expected=item.get("expectedProvided").asBoolean();
            tests.validate(def,List.of(new ExerciseTestCases.Write(null,item.get("input"),expected,item.get("expected"),cmp,expected,null)),List.of());
            var c=(ObjectNode)item;
            c.put("suggestionId",uid("sug")).put("comparisonEligible",false)
                    .put("verificationStatus","UNVERIFIED").put("expectedSource",expected ? "MODEL_SUGGESTED" : null);
            c.set("comparator",mapper.valueToTree(cmp));
        }
    }
    @GetMapping("/extractions/{key}")
    ApiResponse<ObjectNode> get(@PathVariable String key,HttpServletRequest req) {
        query(req,"");
        var result=store.get(owner(req),"extraction",key);
        long current=exercises.draft(owner(req),str(result,"exerciseId")).draftRevision();
        return ok(req,result.put("status",current==result.get("sourceDraftRevision").asLong() ? "READY" : "STALE"));
    }
}
