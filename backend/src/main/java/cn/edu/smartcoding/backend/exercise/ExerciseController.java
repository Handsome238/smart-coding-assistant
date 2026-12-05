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
    public ExerciseController(ExerciseService service, ExerciseConfirmationService confirmations) {
        this.service = service;
        this.confirmations = confirmations;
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
    private static String owner(HttpServletRequest request) { return RequestContext.session(request).learnerId(); }
}
