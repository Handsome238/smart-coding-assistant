package cn.edu.smartcoding.backend.config;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Server-owned limits; clients cannot enable unfinished capabilities. */
@ConfigurationProperties("app")
public record AppProperties(Security security, Limits limits, Runner runner) {
    public record Security(Duration sessionTtl, Duration idempotencyTtl, int requestsPerMinute) {}

    public record Runner(String baseUrl, String serviceToken) {}

    public record Limits(
            int sourceBytes, int inputBytes, int concurrentTasks, int compileMs,
            int runMs, int searchMs, int traceEvents, int outputBytes, int tutorMs,
            int userCases, int statementChars, int maxToolRounds,
            int maxToolCallsPerRound, int maxToolCalls, int requestBytes) {
        public Map<String, Integer> toResponse() {
            var result = new LinkedHashMap<String, Integer>();
            result.put("sourceBytes", sourceBytes);
            result.put("inputBytes", inputBytes);
            result.put("concurrentTasks", concurrentTasks);
            result.put("compileMs", compileMs);
            result.put("runMs", runMs);
            result.put("searchMs", searchMs);
            result.put("traceEvents", traceEvents);
            result.put("outputBytes", outputBytes);
            result.put("tutorMs", tutorMs);
            result.put("userCases", userCases);
            result.put("statementChars", statementChars);
            result.put("maxToolRounds", maxToolRounds);
            result.put("maxToolCallsPerRound", maxToolCallsPerRound);
            result.put("maxToolCalls", maxToolCalls);
            result.put("requestBytes", requestBytes);
            return result;
        }
    }
}
