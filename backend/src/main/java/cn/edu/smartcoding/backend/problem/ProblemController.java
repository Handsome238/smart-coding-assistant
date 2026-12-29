package cn.edu.smartcoding.backend.problem;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.exercise.ExerciseCursor;
import cn.edu.smartcoding.backend.submission.Contexts;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Set;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/problems")
public class ProblemController {
    private final ProblemCatalog catalog;
    private final ObjectMapper json;
    private final WorkspaceStore store;
    private final ExerciseCursor cursors;

    private final cn.edu.smartcoding.backend.runner.RunnerClient runner;
    private final cn.edu.smartcoding.backend.runner.Counterexamples search;
    public ProblemController(ProblemCatalog catalog, ObjectMapper json, WorkspaceStore store, ExerciseCursor cursors,
                             cn.edu.smartcoding.backend.runner.RunnerClient runner,
                             cn.edu.smartcoding.backend.runner.Counterexamples search) {
        this.runner = runner;
        this.search = search;
        this.catalog = catalog;
        this.json = json;
        this.store = store;
        this.cursors = cursors;
    }
    private ObjectNode summary(ProblemCatalog.Problem p) {
        var result = select(p.metadata(),"difficulty topics").put("id",p.id()).put("version",p.version())
                .put("title",p.definition().title());
        result.putArray("languages").add("java");
        result.putObject("capabilities").put("run",runner.available()).put("judge",runner.available() && !p.cases().isEmpty()
                        && Boolean.TRUE.equals(p.definition().constraintsConfirmed()))
                .put("trace",runner.traceAvailable()).put("prediction",false).put("counterexample",search.strategy(p).isPresent());
        return result;
    }
    @GetMapping
    ApiResponse<ObjectNode> list(HttpServletRequest req) {
        query(req,"language difficulty topicId cursor limit");
        if (req.getParameter("language")!=null) Contexts.language(req.getParameter("language"));
        String difficulty = req.getParameter("difficulty"), topic = req.getParameter("topicId");
        if (difficulty!=null && !Set.of("BASIC","CORE","ADVANCED").contains(difficulty)) throw bad("difficulty");
        if (topic!=null) id(topic);
        var q = store.pageQuery(req,"problems");
        var anchor = cursors.decode(owner(req),q);
        var page = json.createObjectNode().putNull("nextCursor").put("hasMore",false);
        var items = page.putArray("items");
        for (String key : catalog.published()) {
            if (anchor!=null && key.compareTo(anchor.exerciseId())<=0) continue;
            var item = summary(catalog.read(key,null));
            if (difficulty!=null && !difficulty.equals(item.path("difficulty").asText())) continue;
            if (topic!=null && !json.convertValue(item.get("topics"),java.util.List.class).contains(topic)) continue;
            if (items.size()==q.limit()) {
                var last = new ExerciseCursor.Anchor(null, Instant.EPOCH, str(items.get(items.size()-1),"id"));
                page.put("hasMore",true).put("nextCursor",cursors.encode(owner(req),q,last));
                break;
            }
            items.add(item);
        }
        return ok(req,page);
    }
    @GetMapping("/{key}")
    ApiResponse<ObjectNode> detail(@PathVariable String key, HttpServletRequest req) {
        query(req,"language version");
        Contexts.language(req.getParameter("language"));
        String version = req.getParameter("version");
        if ("0".equals(version)) throw bad("version");
        var p = catalog.read(key, version==null ? null : decimal(version,"version"));
        var result = summary(p);
        result.remove("languages");
        result.put("language","java").put("sourceType","CURATED").put("testVersion",p.testVersion())
                .put("template",str(p.metadata(),"template"));
        result.setAll(select(json.valueToTree(p.definition()),"entrySpec statement inputSchema outputSchema"));
        result.set("constraintsText",json.valueToTree(p.definition().constraints()));
        var examples = result.putArray("examples");
        for (var c : p.cases()) if ("PUBLIC".equals(c.path("visibility").asText())) examples.add(select(c,"input expected"));
        return ok(req,result);
    }
}
