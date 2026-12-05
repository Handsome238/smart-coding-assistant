package cn.edu.smartcoding.runner.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;
import cn.edu.smartcoding.runner.config.RunnerProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Correlation and service identity checks precede any future student-code handling. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RunnerBoundaryFilter extends OncePerRequestFilter {
    public static final String REQUEST_ID = "runner.requestId";
    private static final Pattern REQUEST_ID_PATTERN = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private final RunnerProperties properties;
    private final ObjectMapper mapper;

    public RunnerBoundaryFilter(RunnerProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String suppliedId = request.getHeader("X-Request-Id");
        String requestId = suppliedId != null && REQUEST_ID_PATTERN.matcher(suppliedId).matches()
                ? suppliedId : UUID.randomUUID().toString();
        request.setAttribute(REQUEST_ID, requestId);
        response.setHeader("X-Request-Id", requestId);
        response.setHeader("Cache-Control", "no-store");

        // MVC decodes escaped path segments and removes matrix parameters. Protect every
        // non-health request so those route aliases cannot evade a raw-prefix check.
        if (request.getRequestURI().equals(request.getContextPath() + "/actuator/health")) {
            chain.doFilter(request, response);
            return;
        }
        if (properties.serviceToken() == null || properties.serviceToken().isBlank()) {
            reject(response, 503, "RUNNER_UNAVAILABLE", "执行器尚未配置服务凭证", requestId);
            return;
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ")
                || !MessageDigest.isEqual(
                    properties.serviceToken().getBytes(StandardCharsets.UTF_8),
                    authorization.substring(7).getBytes(StandardCharsets.UTF_8))) {
            reject(response, 401, "RUNNER_UNAUTHORIZED", "执行器服务身份无效", requestId);
            return;
        }
        if (request.getContentLengthLong() > RunnerProperties.MAX_REQUEST_BYTES) {
            reject(response, 413, "PAYLOAD_TOO_LARGE", "内部请求正文超过 4 MiB", requestId);
            return;
        }
        // No execution endpoint reads a body at this stage. A bounded streaming decoder
        // must replace this header-only early check when task acceptance is implemented.
        chain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, int status, String code,
                        String message, String requestId) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(),
                RunnerErrorResponse.of(code, message, requestId, false));
    }
}
