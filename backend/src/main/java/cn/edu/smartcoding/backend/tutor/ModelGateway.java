package cn.edu.smartcoding.backend.tutor;

import java.util.List;

/** Provider boundary. The teaching service must supply validated evidence before calling it. */
public interface ModelGateway {
    String generate(ModelRequest request);

    record ModelRequest(String operation, String prompt, List<String> evidenceRefs) {}
}
