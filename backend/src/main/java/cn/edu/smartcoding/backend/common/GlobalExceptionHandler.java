package cn.edu.smartcoding.backend.common;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.transaction.CannotCreateTransactionException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiResponse<Void>> api(ApiException error, HttpServletRequest request) {
        var response = ResponseEntity.status(error.status());
        if (error.status() == 429 || error.code().equals("REQUEST_IN_PROGRESS")) response.header("Retry-After", "1");
        return response.body(ApiResponse.failure(error, RequestContext.id(request)));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> validation(MethodArgumentNotValidException error,
                                                HttpServletRequest request) {
        var details = error.getBindingResult().getFieldErrors().stream()
                .map(e -> new ApiResponse.FieldError(e.getField(), e.getDefaultMessage())).toList();
        return api(new ApiException(400, "VALIDATION_ERROR", "请求参数不合法", false, details), request);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ApiResponse<Void>> missingHeader(MissingRequestHeaderException error,
                                                   HttpServletRequest request) {
        return api(ApiException.invalid(error.getHeaderName(), "请求头必填"), request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> invalidBody(HttpServletRequest request) {
        return api(ApiException.invalid("body", "JSON 格式、字段或类型不符合接口约定"), request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiResponse<Void>> missing(HttpServletRequest request) {
        return api(new ApiException(404, "RESOURCE_NOT_FOUND", "资源不存在或尚未开放"), request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiResponse<Void>> method(HttpServletRequest request) {
        return api(new ApiException(405, "VALIDATION_ERROR", "该路径不支持此请求方法"), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiResponse<Void>> mediaType(HttpServletRequest request) {
        return api(new ApiException(415, "VALIDATION_ERROR", "请求正文必须采用 application/json"), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> unexpected(Exception error, HttpServletRequest request) {
        LOG.error("Request {} failed: {}", RequestContext.id(request), error.getClass().getSimpleName());
        return api(new ApiException(500, "INTERNAL_ERROR", "服务处理失败，请凭请求编号定位", false, List.of()), request);
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessException.class,
            RecoverableDataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<ApiResponse<Void>> storageUnavailable(HttpServletRequest request) {
        return api(new ApiException(503, "SERVICE_UNAVAILABLE", "存储服务暂不可用", true, List.of()), request);
    }
}
