package cn.edu.smartcoding.backend.common;

import java.util.List;

public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    private final boolean retryable;
    private final List<ApiResponse.FieldError> details;

    public ApiException(int status, String code, String message) {
        this(status, code, message, false, List.of());
    }

    public ApiException(int status, String code, String message, boolean retryable,
                        List<ApiResponse.FieldError> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryable = retryable;
        this.details = List.copyOf(details);
    }

    public static ApiException invalid(String field, String reason) {
        return new ApiException(400, "VALIDATION_ERROR", "请求参数不合法", false,
                List.of(new ApiResponse.FieldError(field, reason)));
    }

    public int status() { return status; }
    public String code() { return code; }
    public boolean retryable() { return retryable; }
    public List<ApiResponse.FieldError> details() { return details; }
}
