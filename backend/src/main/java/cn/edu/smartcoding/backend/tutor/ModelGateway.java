package cn.edu.smartcoding.backend.tutor;

import java.util.List;

/** Provider boundary. The teaching service must supply validated evidence before calling it. */
public interface ModelGateway {
    boolean available();
    String promptVersion();
    String modelName();
    boolean evidenceEnabled();
    Generation generate(ModelRequest request);

    record Generation(String text, String model, Integer promptTokens, Integer completionTokens, Integer totalTokens) {}

    record ModelRequest(String operation, String rules, String prompt, List<String> evidenceRefs) {}
}
