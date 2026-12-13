package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.task.TaskEngine;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class RunController {
    private final WorkspaceStore store;
    private final JobFactory jobs;
    private final RunnerClient client;
    private final ExecutionService execution;
    private final TaskEngine tasks;
    public RunController(WorkspaceStore store, JobFactory jobs, RunnerClient client, ExecutionService execution, TaskEngine tasks) {
        this.store=store; this.jobs=jobs; this.client=client; this.execution=execution; this.tasks=tasks;
    }
    @PostMapping("/submissions/{key}/{action:runs|traces}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ApiResponse<ObjectNode> start(@PathVariable String key, @PathVariable String action,
                                  @RequestBody ObjectNode body, HttpServletRequest req) {
        boolean trace=action.equals("traces");
        String scope=trace ? "TRACE" : str(body,"scope");
        if (!trace && "TRACE".equals(scope)) throw bad("scope");
        boolean input=trace || scope.equals("CUSTOM");
        fields(body,trace ? "inputRef" : input ? "scope inputRef" : "scope","");
        String user=owner(req);
        return ok(req,store.post(req,body,() -> {
            var sub=store.get(user,"submission",key);
            var task=uid("t");
            var deadline=store.now().plusSeconds(120);
            var job=jobs.build(user,sub,task,scope,input ? str(body,"inputRef") : null,deadline);
            if (trace ? !client.traceAvailable() : !client.available()) throw RunnerClient.unavailable();
            return tasks.enqueue(user,sub,task,trace ? "TRACE" : "RUN",null,deadline,execution.work(user,job));
        }));
    }
    @GetMapping("/traces/{key}")
    ApiResponse<ObjectNode> trace(@PathVariable String key,HttpServletRequest req) {
        query(req,"");
        return ok(req,store.get(owner(req),"trace",key));
    }
    @GetMapping("/traces/{key}/events")
    ApiResponse<ObjectNode> events(@PathVariable String key,HttpServletRequest req) {
        query(req,"afterEventId limit");
        var manifest=store.get(owner(req),"trace",key);
        int total=manifest.get("eventCount").asInt();
        String cursor=req.getParameter("afterEventId");
        long after=cursor==null ? 0 : decimal(cursor,"afterEventId");
        if (after>total) throw bad("afterEventId");
        long end=Math.min(total,after+store.limit(req,50));
        var page=JsonNodeFactory.instance.objectNode().put("hasMore",end<total).put("nextAfterEventId",end);
        var items=page.putArray("items");
        for (long i=after+1;i<=end;i++) items.add(store.get(owner(req),"event",key+"-"+i));
        return ok(req,page);
    }
}
