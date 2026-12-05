package cn.edu.smartcoding.backend.session;

import cn.edu.smartcoding.backend.common.ApiResponse;
import cn.edu.smartcoding.backend.common.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sessions")
public class SessionController {
    private final SessionService sessions;

    public SessionController(SessionService sessions) {
        this.sessions = sessions;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<CreatedSession> create(
            @RequestHeader("X-Client-Id") String clientId,
            @RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody CreateSessionRequest body, HttpServletRequest request) {
        return ApiResponse.success(sessions.create(clientId, key, body), RequestContext.id(request));
    }

    @GetMapping("/current")
    ApiResponse<SessionView> current(HttpServletRequest request) {
        return ApiResponse.success(RequestContext.session(request), RequestContext.id(request));
    }

    @DeleteMapping("/current")
    ApiResponse<Map<String, Boolean>> revoke(HttpServletRequest request) {
        sessions.revoke(RequestContext.session(request));
        return ApiResponse.success(Map.of("revoked", true), RequestContext.id(request));
    }
}
