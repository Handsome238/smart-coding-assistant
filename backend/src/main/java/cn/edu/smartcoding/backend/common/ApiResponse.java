package cn.edu.smartcoding.backend.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public record ApiResponse<T>(
        String code, String message, T data,
        @JsonInclude(JsonInclude.Include.NON_NULL) ErrorBody error,
        String requestId) {
    public static <T> ApiResponse<T> success(T data, String requestId) {
        return new ApiResponse<>("OK", "成功", data, null, requestId);
    }

    public static ApiResponse<Void> failure(ApiException error, String requestId) {
        return new ApiResponse<>(error.code(), error.getMessage(), null,
                new ErrorBody(error.retryable(), error.details()), requestId);
    }

    public record ErrorBody(boolean retryable, List<FieldError> details) {}
    public record FieldError(String field, String reason) {}
}
