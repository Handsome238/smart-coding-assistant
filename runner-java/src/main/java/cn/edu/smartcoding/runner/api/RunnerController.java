package cn.edu.smartcoding.runner.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Known contract routes are explicitly unavailable until the isolated adapter exists. */
@RestController
@RequestMapping("/internal/runner/jobs")
public class RunnerController {
    @PostMapping
    public ResponseEntity<RunnerErrorResponse> submit(HttpServletRequest request) {
        return unavailable(request);
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<RunnerErrorResponse> snapshot(HttpServletRequest request) {
        return unavailable(request);
    }

    @PostMapping("/{jobId}/cancel")
    public ResponseEntity<RunnerErrorResponse> cancel(HttpServletRequest request) {
        return unavailable(request);
    }

    @GetMapping("/{jobId}/trace-events")
    public ResponseEntity<RunnerErrorResponse> traceEvents(HttpServletRequest request) {
        return unavailable(request);
    }

    private ResponseEntity<RunnerErrorResponse> unavailable(HttpServletRequest request) {
        return ResponseEntity.unprocessableEntity().body(RunnerErrorResponse.of(
                "CAPABILITY_UNAVAILABLE", "隔离执行、任务存储与真实追踪尚未接入",
                (String) request.getAttribute(RunnerBoundaryFilter.REQUEST_ID), false));
    }
}
