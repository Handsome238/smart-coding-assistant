package cn.edu.smartcoding.backend.task;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.Set;

@RestController
@RequestMapping("/api")
public class TaskController {
    private final TaskEngine engine;
    private final WorkspaceStore store;
    public TaskController(TaskEngine engine, WorkspaceStore store) {
        this.engine = engine;
        this.store = store;
    }
    @GetMapping("/tasks/{key}")
    ApiResponse<ObjectNode> get(@PathVariable String key,HttpServletRequest req) {
        query(req,"");
        return ok(req,store.get(owner(req),"task",key));
    }
    @GetMapping("/tasks")
    ApiResponse<ObjectNode> list(HttpServletRequest req) {
        query(req,"submissionId type cursor limit");
        String submission = req.getParameter("submissionId"), type = req.getParameter("type");
        store.get(owner(req),"submission",submission);
        if (type!=null && !Set.of("RUN","TRACE","COUNTEREXAMPLE","TUTOR").contains(type)) throw bad("type");
        var page = store.page(req,"task",submission,type);
        for (var item : page.get("items")) ((ObjectNode)item).retain(
                (CONTEXT+" taskId type state codeHash submissionId resultRef createdAt").split(" "));
        return ok(req,page);
    }
    @PostMapping("/tasks/{key}/cancel")
    ApiResponse<ObjectNode> cancel(@PathVariable String key, @RequestBody ObjectNode body, HttpServletRequest req) {
        fields(body,"","");
        return ok(req,store.post(req,body,() -> engine.cancel(owner(req),key)));
    }
    @GetMapping("/evidence/{key}")
    ApiResponse<ObjectNode> evidence(@PathVariable String key, HttpServletRequest req) {
        query(req,"");
        return ok(req,store.get(owner(req),"evidence",key));
    }
}
