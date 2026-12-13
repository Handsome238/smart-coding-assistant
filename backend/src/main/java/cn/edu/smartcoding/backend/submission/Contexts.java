package cn.edu.smartcoding.backend.submission;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.exercise.*;
import cn.edu.smartcoding.backend.problem.ProblemCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

@Service
public class Contexts {
    private final ExerciseService exercises;
    private final ProblemCatalog catalog;
    private final ObjectMapper mapper;
    public Contexts(ExerciseService exercises, ProblemCatalog catalog, ObjectMapper mapper) {
        this.exercises = exercises;
        this.catalog = catalog;
        this.mapper = mapper;
    }
    public record Binding(ExerciseDefinition definition, ArrayNode cases, ProblemCatalog.Problem problem) {}

    public ObjectNode fromQuery(HttpServletRequest req, String extras) {
        query(req,CONTEXT + " " + extras);
        var c = mapper.createObjectNode();
        for (String k : CONTEXT.split(" ")) {
            var v = req.getParameter(k);
            if (v == null) c.putNull(k);
            else if (k.endsWith("Version")) c.put(k,decimal(v,k));
            else c.put(k,v);
        }
        resolve(owner(req),c);
        return c;
    }

    public Binding resolve(String user, ObjectNode body) {
        var c = context(body);
        fields(c,CONTEXT,"");
        String type = str(c,"sourceType");
        if (!type.equals("CURATED") && (!c.get("problemId").isNull() || !c.get("problemVersion").isNull())) throw bad("problemId");
        if (!type.equals("CUSTOM") && (!c.get("exerciseId").isNull() || !c.get("exerciseVersion").isNull())) throw bad("exerciseId");
        return switch (type) {
            case "FREE_CODE" -> {
                if (!c.get("testVersion").isNull()) throw bad("testVersion");
                yield new Binding(null,mapper.createArrayNode(),null);
            }
            case "CUSTOM" -> {
                var key = id(str(c,"exerciseId"));
                long ev = number(c,"exerciseVersion",1), tv = number(c,"testVersion",1);
                var view = exercises.getConfirmed(user,key,ev,tv);
                yield new Binding(view.definition(), mapper.valueToTree(view.testSet().cases()),null);
            }
            case "CURATED" -> {
                var problem = catalog.read(str(c,"problemId"),number(c,"problemVersion",1));
                if (problem.testVersion()!=number(c,"testVersion",1))
                    throw new ApiException(409,"TEST_VERSION_MISMATCH","测试版本与题目不匹配");
                yield new Binding(problem.definition(),problem.cases(),problem);
            }
            default -> throw bad("sourceType");
        };
    }
    public static void language(String language) {
        if ("c".equals(language)) throw new ApiException(403,"FEATURE_DISABLED","C 语言尚未开放");
        if (!"java".equals(language)) throw bad("language");
    }
    public static String resource(JsonNode c) {
        return c.path("exerciseId").asText(c.path("problemId").asText("FREE_CODE"));
    }
    public static boolean same(JsonNode a, JsonNode b) {
        for (String k : CONTEXT.split(" ")) {
            if (!a.has(k) || !b.has(k) || !java.util.Objects.equals(a.get(k).asText(null),b.get(k).asText(null))) return false;
        }
        return true;
    }
}
