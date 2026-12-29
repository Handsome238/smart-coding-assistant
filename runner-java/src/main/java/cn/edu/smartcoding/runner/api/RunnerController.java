package cn.edu.smartcoding.runner.api;

import cn.edu.smartcoding.runner.config.RunnerProperties;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static cn.edu.smartcoding.runner.api.JobContract.*;

@RestController
@RequestMapping("/internal/runner/jobs")
public class RunnerController {
    private final Jobs jobs;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final boolean trace;
    private final String version;

    public RunnerController(Jobs jobs,ObjectMapper mapper,@Value("${runner.enabled:false}") boolean enabled,
            @Value("${runner.trace-enabled:false}") boolean trace,@Value("${runner.version:java-21-r1}") String version) {
        this.jobs=jobs;
        this.mapper=mapper;
        this.enabled=enabled;
        this.trace=trace;
        this.version=version;
    }
    private void check(boolean available) {
        if (!enabled || !available) throw new Invalid(422,"CAPABILITY_UNAVAILABLE");
    }
    private ObjectNode body(HttpServletRequest req) {
        try {
            int max=RunnerProperties.MAX_REQUEST_BYTES;
            byte[] bytes=req.getInputStream().readNBytes(max+1);
            if (bytes.length>max) throw new Invalid(413,"PAYLOAD_TOO_LARGE");
            var obj=mapper.readerFor(ObjectNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).<ObjectNode>readValue(bytes);
            require(obj!=null);
            return obj;
        } catch (IOException ex) { throw new Invalid(400,"VALIDATION_ERROR"); }
    }
    private ResponseEntity<ObjectNode> ok(HttpServletRequest req,int status,ObjectNode data) {
        var result=mapper.createObjectNode().put("code","OK").put("message","OK").putNull("error")
                .put("requestId",(String)req.getAttribute(RunnerBoundaryFilter.REQUEST_ID));
        result.set("data",data);
        return ResponseEntity.status(status).body(result);
    }

    @PostMapping
    public ResponseEntity<ObjectNode> submit(HttpServletRequest req) {
        check(true);
        var job=body(req);
        check(trace || !"TRACE".equals(job.path("mode").asText()));
        var deadline=validate(job,version);
        return ok(req,202,jobs.submit(job,deadline));
    }
    @GetMapping("/{jobId}")
    public ResponseEntity<ObjectNode> snapshot(@PathVariable String jobId,HttpServletRequest req) {
        check(true);
        return ok(req,200,jobs.get(jobId).snapshot());
    }
    @PostMapping("/{jobId}/cancel")
    public ResponseEntity<ObjectNode> cancel(@PathVariable String jobId,HttpServletRequest req) {
        check(true);
        var command=body(req);
        require("attempt-1".equals(command.path("attemptId").asText()) && (!command.has("reason") ||
                command.path("reason").isTextual() && command.get("reason").asText().length()<=200));
        return ok(req,200,jobs.get(jobId).cancel());
    }
    @GetMapping("/{jobId}/trace-events")
    public ResponseEntity<ObjectNode> traceEvents(@PathVariable String jobId,HttpServletRequest req) {
        check(trace);
        try {
            int after=Integer.parseInt(req.getParameter("afterEventId")==null?"0":req.getParameter("afterEventId"));
            int limit=Integer.parseInt(req.getParameter("limit")==null?"50":req.getParameter("limit"));
            return ok(req,200,jobs.get(jobId).page(after,limit));
        } catch (NumberFormatException ex) { throw new Invalid(400,"VALIDATION_ERROR"); }
    }
    @ExceptionHandler(Invalid.class)
    ResponseEntity<RunnerErrorResponse> error(Invalid e,HttpServletRequest req) {
        var response=ResponseEntity.status(e.status);
        if (e.status==429) response.header("Retry-After","2");
        return response.body(RunnerErrorResponse.of(e.getMessage(),"执行请求未被接受，请检查参数或服务配置",
                (String)req.getAttribute(RunnerBoundaryFilter.REQUEST_ID),Set.of(429,503).contains(e.status)));
    }
}
