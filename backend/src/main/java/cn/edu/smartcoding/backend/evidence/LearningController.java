package cn.edu.smartcoding.backend.evidence;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.submission.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class LearningController {
    private final WorkspaceStore store;
    private final Contexts contexts;
    private final LearningRecords records;
    public LearningController(WorkspaceStore store, Contexts contexts, LearningRecords records) {
        this.store=store; this.contexts=contexts; this.records=records;
    }
    @GetMapping("/learning/profile")
    ApiResponse<ObjectNode> profile(HttpServletRequest req) {
        query(req,"");
        return ok(req,records.profile(owner(req)));
    }
    @GetMapping("/learning/mistakes")
    ApiResponse<ObjectNode> mistakes(HttpServletRequest req) {
        return ok(req,CodeController.historyPage(store,req,"mistake"));
    }
    @PostMapping("/submissions/{key}/reference-view")
    ApiResponse<ObjectNode> reference(@PathVariable String key, @RequestBody ObjectNode body, HttpServletRequest req) {
        fields(body,"confirmed","");
        if (!BooleanNode.TRUE.equals(body.get("confirmed"))) throw bad("confirmed");
        String user=owner(req);
        return ok(req,store.post(req,body,() -> {
            var sub=store.get(user,"submission",key);
            var problem=contexts.resolve(user,sub).problem();
            if (problem==null || !problem.reference().path("source").isTextual())
                throw new ApiException(409,"REFERENCE_UNAVAILABLE","当前题目没有审核参考解");
            var view=select(sub,"problemId problemVersion language");
            view.setAll(select(problem.reference(),"source explanation"));
            return view.put("learningEventId",records.hint(user,sub,4));
        }));
    }
}
