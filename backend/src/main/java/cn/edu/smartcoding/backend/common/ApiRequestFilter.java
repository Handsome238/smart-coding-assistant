package cn.edu.smartcoding.backend.common;

import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.session.SessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class ApiRequestFilter extends OncePerRequestFilter {
    private final SessionService sessions;
    private final AppProperties properties;
    private final ObjectMapper mapper;
    private final RequestRateLimiter rateLimiter;

    public ApiRequestFilter(SessionService sessions, AppProperties properties,
                            ObjectMapper mapper, RequestRateLimiter rateLimiter) {
        this.sessions = sessions;
        this.properties = properties;
        this.mapper = mapper;
        this.rateLimiter = rateLimiter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String requestId = request.getHeader("X-Request-Id");
        if (requestId == null || !requestId.matches("[A-Za-z0-9-]{1,64}")) {
            requestId = "req-" + UUID.randomUUID();
        }
        request.setAttribute(RequestContext.REQUEST_ID, requestId);
        response.setHeader("X-Request-Id", requestId);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Cache-Control", "no-store");
        try {
            String path = applicationPath(request);
            if (path.equals("/actuator/health")
                    && Set.of("GET", "HEAD").contains(request.getMethod())) {
                chain.doFilter(request, response);
                return;
            }
            boolean create = request.getMethod().equals("POST")
                    && path.equals("/api/sessions");
            if (create) {
                rateLimiter.check("create:" + request.getRemoteAddr() + ":" + request.getHeader("X-Client-Id"));
            } else {
                var session = sessions.authenticate(request.getHeader("Authorization"));
                request.setAttribute(RequestContext.SESSION, session);
                rateLimiter.check(session.learnerId());
            }
            if (Set.of("/api/sessions", "/api/sessions/current", "/api/capabilities")
                    .contains(path) && request.getQueryString() != null) {
                throw ApiException.invalid("query", "此接口不接受查询参数");
            }
            int limit = properties.limits().requestBytes();
            if (request.getContentLengthLong() > limit) {
                throw tooLarge();
            }
            byte[] body = request.getInputStream().readNBytes(limit + 1);
            if (body.length > limit) {
                throw tooLarge();
            }
            if ((request.getMethod().equals("GET") || request.getMethod().equals("DELETE")) && body.length > 0) {
                throw ApiException.invalid("body", "此接口不接受请求体");
            }
            chain.doFilter(new BufferedRequest(request, body), response);
        } catch (ApiException error) {
            response.setStatus(error.status());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            if (error.status() == 429) {
                response.setHeader("Retry-After", "60");
            }
            mapper.writeValue(response.getOutputStream(), ApiResponse.failure(error, requestId));
        } catch (DataAccessResourceFailureException | TransientDataAccessException
                 | RecoverableDataAccessException | CannotCreateTransactionException error) {
            response.setStatus(503);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            var unavailable = new ApiException(503, "SERVICE_UNAVAILABLE", "存储服务暂不可用", true, java.util.List.of());
            mapper.writeValue(response.getOutputStream(), ApiResponse.failure(unavailable, requestId));
        } catch (DataAccessException error) {
            response.setStatus(500);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            var failure = new ApiException(500, "INTERNAL_ERROR", "服务处理失败，请凭请求编号定位");
            mapper.writeValue(response.getOutputStream(), ApiResponse.failure(failure, requestId));
        }
    }

    private static String applicationPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (!uri.startsWith(context)) throw ApiException.invalid("path", "请求路径不合法");
        String path = uri.substring(context.length());
        // These aliases can be decoded or normalized differently by the container and MVC.
        // Public API paths and resource IDs only require literal ASCII path segments.
        if (!path.startsWith("/") || path.contains("%") || path.contains(";") || path.contains("\\")
                || path.contains("//") || path.contains("/./") || path.contains("/../")
                || path.endsWith("/.") || path.endsWith("/..")) {
            throw ApiException.invalid("path", "请使用接口约定的规范路径");
        }
        return path;
    }

    private static ApiException tooLarge() {
        return new ApiException(413, "PAYLOAD_TOO_LARGE", "请求正文超过允许大小");
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        BufferedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            var input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public int read(byte[] bytes, int offset, int length) {
                    return input.read(bytes, offset, length);
                }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("Only blocking JSON requests are supported");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
