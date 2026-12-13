package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.problem.ProblemCatalog;
import java.time.Instant;

/** B supplies an audited, cooperative search implementation per published domain. */
public interface CounterexampleStrategy {
    String name();
    boolean supports(ProblemCatalog.Problem problem);
    ObjectNode search(ProblemCatalog.Problem problem, ObjectNode submission, String taskId,
                      String seed, Instant deadline) throws Exception;
    boolean cancel(String taskId);
}
