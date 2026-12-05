package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiResponse;
import cn.edu.smartcoding.backend.common.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/exercises")
public class ExerciseController {
    private final ExerciseService service;
    private final ExerciseConfirmationService confirmations;
    private final ExerciseVersionService versions;
    public ExerciseController(ExerciseService service, ExerciseConfirmationService confirmations, ExerciseVersionService versions) {
        this.service = service;
        this.confirmations = confirmations;
        this.versions = versions;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ExerciseDtos.Created> create(
            @RequestHeader("Idempotency-Key") String key, @RequestBody ExerciseDtos.CreateRequest body,
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        ExerciseQuery.none(query);
        return ApiResponse.success(service.create(owner(request), key, body), RequestContext.id(request));
    }
    @GetMapping
    ApiResponse<ExerciseDtos.Page<ExerciseDtos.Summary>> list(
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        return ApiResponse.success(service.list(owner(request), ExerciseQuery.list(query)), RequestContext.id(request));
    }
    @GetMapping("/{exerciseId}")
    ApiResponse<ExerciseDtos.View> get(@PathVariable String exerciseId,
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        return ApiResponse.success(service.get(owner(request), exerciseId, ExerciseQuery.versions(query)), RequestContext.id(request));
    }
    @GetMapping("/{exerciseId}/draft")
    ApiResponse<ExerciseDtos.Draft> draft(@PathVariable String exerciseId,
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        ExerciseQuery.none(query);
        return ApiResponse.success(service.draft(owner(request), exerciseId), RequestContext.id(request));
    }
    @PutMapping("/{exerciseId}/draft")
    ApiResponse<ExerciseDtos.Draft> update(@PathVariable String exerciseId,
            @RequestBody ExerciseDtos.UpdateRequest body, @RequestParam MultiValueMap<String, String> query,
            HttpServletRequest request) {
        ExerciseQuery.none(query);
        return ApiResponse.success(service.update(owner(request), exerciseId, body), RequestContext.id(request));
    }
    @PostMapping("/{exerciseId}/confirm")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ExerciseDtos.Confirmed> confirm(@PathVariable String exerciseId,
            @RequestHeader("Idempotency-Key") String key, @RequestBody ExerciseDtos.ConfirmRequest body,
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        ExerciseQuery.none(query);
        return ApiResponse.success(confirmations.confirm(owner(request), exerciseId, key, body), RequestContext.id(request));
    }
    @GetMapping("/{exerciseId}/tests")
    ApiResponse<ExerciseTestCases.TestSet> tests(@PathVariable String exerciseId,
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        return ApiResponse.success(versions.getTests(owner(request), exerciseId, ExerciseQuery.versions(query)), RequestContext.id(request));
    }
    @PutMapping("/{exerciseId}/tests")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ExerciseTestCases.TestSet> updateTests(@PathVariable String exerciseId,
            @RequestBody ExerciseDtos.UpdateTestsRequest body, @RequestParam MultiValueMap<String, String> query,
            HttpServletRequest request) {
        ExerciseQuery.none(query);
        return ApiResponse.success(versions.updateTests(owner(request), exerciseId, body), RequestContext.id(request));
    }
    @GetMapping("/{exerciseId}/history")
    ApiResponse<ExerciseDtos.Page<ExerciseHistoryRepository.Item>> history(@PathVariable String exerciseId,
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        return ApiResponse.success(versions.history(owner(request), exerciseId, ExerciseQuery.history(query)), RequestContext.id(request));
    }
    @PostMapping("/{exerciseId}/restore")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ExerciseDtos.Restored> restore(@PathVariable String exerciseId,
            @RequestHeader("Idempotency-Key") String key, @RequestBody ExerciseDtos.RestoreRequest body,
            @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
        ExerciseQuery.none(query);
        return ApiResponse.success(versions.restore(owner(request), exerciseId, key, body), RequestContext.id(request));
    }
    private static String owner(HttpServletRequest request) { return RequestContext.session(request).learnerId(); }
}
