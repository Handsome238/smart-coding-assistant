package cn.edu.smartcoding.backend.capability;

import cn.edu.smartcoding.backend.common.ApiResponse;
import cn.edu.smartcoding.backend.common.RequestContext;
import cn.edu.smartcoding.backend.config.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CapabilityController {
    private final AppProperties properties;
    private final cn.edu.smartcoding.backend.tutor.ModelGateway model;

    private final cn.edu.smartcoding.backend.runner.RunnerClient runner;
    private final cn.edu.smartcoding.backend.runner.Counterexamples search;
    public CapabilityController(AppProperties properties, cn.edu.smartcoding.backend.runner.RunnerClient runner,
                                cn.edu.smartcoding.backend.runner.Counterexamples search, cn.edu.smartcoding.backend.tutor.ModelGateway model) {
        this.model = model;
        this.runner = runner;
        this.search = search;
        this.properties = properties;
    }

    @GetMapping("/api/capabilities")
    ApiResponse<Capabilities> capabilities(HttpServletRequest request) {
        var features = new LinkedHashMap<String, Boolean>();
        for (String feature : List.of("courseRetrieval", "counterexample", "prediction",
                "customExercises", "freeCode", "exerciseExtraction", "algorithmViews",
                "recommendations", "masteryAssessment", "customCounterexample", "sse", "autonomousMultiTool")) {
            features.put(feature, false);
        }
        features.put("customExerciseDrafts", true);
        features.put("exerciseConfirmation", true);
        features.put("exerciseVersionManagement", true);
        features.put("codeDrafts", true);
        features.put("submissions", true);
        features.put("submissionInputs", true);
        features.put("counterexample", search.available());
        features.put("exerciseExtraction", model.available());
        features.put("conversations", true);
        features.put("modelTutor", model.available());
        features.put("customExercises", runner.available());
        features.put("freeCode", runner.available());
        var result = new Capabilities(
                List.of(new Language("java", true, runner.available(), runner.available(), runner.traceAvailable()),
                        new Language("c", false, false, false, false)),
                features, properties.limits().toResponse());
        return ApiResponse.success(result, RequestContext.id(request));
    }

    public record Capabilities(List<Language> languages, Map<String, Boolean> features,
                               Map<String, Integer> limits) {}
    public record Language(String id, boolean enabled, boolean compile, boolean run, boolean trace) {}
}
