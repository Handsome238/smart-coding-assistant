package cn.edu.smartcoding.backend.submission;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.util.Set;

@RestController
@RequestMapping("/api")
public class CodeController {
    private final WorkspaceStore store;
    private final Contexts contexts;
    private final CodeService codes;
    public CodeController(WorkspaceStore store, Contexts contexts, CodeService codes) {
        this.store = store;
        this.contexts = contexts;
        this.codes = codes;
    }
    @GetMapping("/drafts/lookup")
    ApiResponse<ObjectNode> lookup(HttpServletRequest req) {
        Contexts.language(req.getParameter("language"));
        return ok(req,codes.lookup(owner(req),contexts.fromQuery(req,"language")));
    }
    @GetMapping("/drafts/{key}")
    ApiResponse<ObjectNode> draft(@PathVariable String key, HttpServletRequest req) {
        query(req,"");
        return ok(req,store.get(owner(req),"draft",key));
    }
    @PutMapping("/drafts/{key}")
    ApiResponse<ObjectNode> save(@PathVariable String key, @RequestBody ObjectNode body, HttpServletRequest req) {
        query(req,"");
        return ok(req,codes.save(owner(req),key,body));
    }
    @PostMapping("/submissions")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ObjectNode> submit(@RequestBody ObjectNode body, HttpServletRequest req) {
        return ok(req,store.post(req,body,() -> codes.submit(owner(req),body)));
    }
    @GetMapping("/submissions/{key}")
    ApiResponse<ObjectNode> submission(@PathVariable String key, HttpServletRequest req) {
        query(req,"");
        return ok(req,store.get(owner(req),"submission",key));
    }
    @GetMapping("/submissions")
    ApiResponse<ObjectNode> history(HttpServletRequest req) {
        var page = historyPage(store,req,"submission");
        page.path("items").forEach(item -> ((ObjectNode)item).remove("source"));
        return ok(req,page);
    }
    public static ObjectNode historyPage(WorkspaceStore store, HttpServletRequest req, String kind) {
        query(req,"sourceType exerciseId problemId cursor limit");
        String type = req.getParameter("sourceType");
        String problem = req.getParameter("problemId"), exercise = req.getParameter("exerciseId");
        if (type!=null && !Set.of("CUSTOM","CURATED","FREE_CODE").contains(type)) throw bad("sourceType");
        if (exercise!=null && problem!=null) throw bad("exerciseId");
        if (exercise!=null || problem!=null) {
            String expected = exercise!=null ? "CUSTOM" : "CURATED";
            if (type==null && kind.equals("mistake") || type!=null && !type.equals(expected)) throw bad("sourceType");
            return store.page(req,kind,id(exercise!=null ? exercise : problem),expected);
        }
        return store.page(req,kind,null,type);
    }
    @PostMapping("/submissions/{key}/inputs")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ObjectNode> input(@PathVariable String key, @RequestBody ObjectNode body, HttpServletRequest req) {
        fields(body,"value","");
        String user = owner(req);
        return ok(req,store.post(req,body,() -> codes.input(user,store.get(user,"submission",key),body.get("value"),"CUSTOM")));
    }
    @GetMapping("/inputs/{key}")
    ApiResponse<ObjectNode> input(@PathVariable String key, HttpServletRequest req) {
        query(req,"");
        return ok(req,store.get(owner(req),"input",key));
    }
}
