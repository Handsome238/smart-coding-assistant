package cn.edu.smartcoding.runner.api;

import java.util.List;

/** Matches the shared error envelope in the interface document, section 2. */
public record RunnerErrorResponse(
        String code, String message, Object data, String requestId, Error error) {
    public record Error(boolean retryable, List<Detail> details) { }
    public record Detail(String field, String reason) { }

    public static RunnerErrorResponse of(String code, String message,
                                         String requestId, boolean retryable) {
        return new RunnerErrorResponse(code, message, null, requestId,
                new Error(retryable, List.of()));
    }
}
