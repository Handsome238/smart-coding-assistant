package cn.edu.smartcoding.backend.session;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SessionService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final AppProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public SessionService(JdbcTemplate jdbc, TransactionTemplate transactions, ObjectMapper mapper,
                          AppProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.mapper = mapper;
        this.properties = properties;
        this.clock = clock;
    }

    /** Single-instance starter: lock spans transaction commit, with a DB key as a second guard. */
    public synchronized CreatedSession create(String clientId, String key, CreateSessionRequest request) {
        validateId(clientId, "X-Client-Id");
        validateId(key, "Idempotency-Key");
        if (request.displayName() == null || request.displayName().isBlank()
                || request.displayName().codePointCount(0, request.displayName().length()) > 24) {
            throw ApiException.invalid("displayName", "请输入 1—24 个字符的显示名称");
        }
        String requestHash = sha256(toJson(request));
        return transactions.execute(status -> {
            Instant now = clock.instant();
            jdbc.update("DELETE FROM session_creation_requests WHERE expires_at <= ?", Timestamp.from(now));
            var replay = jdbc.query("""
                    SELECT request_hash, response_json FROM session_creation_requests
                    WHERE client_id = ? AND idempotency_key = ?
                    """, (rs, row) -> new Replay(rs.getString("request_hash"), rs.getString("response_json")), clientId, key);
            if (!replay.isEmpty()) {
                if (!replay.getFirst().hash().equals(requestHash)) {
                    throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "此操作编号已用于不同请求");
                }
                return fromJson(replay.getFirst().json());
            }
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            var created = new CreatedSession("ses-" + UUID.randomUUID(), "l-" + UUID.randomUUID(),
                    request.displayName(), token, now.plus(properties.security().sessionTtl()));
            jdbc.update("""
                    INSERT INTO learner_session
                    (session_id, learner_id, display_name, token_hash, created_at, expires_at, revoked)
                    VALUES (?, ?, ?, ?, ?, ?, false)
                    """, created.sessionId(), created.learnerId(), created.displayName(), sha256(token),
                    Timestamp.from(now), Timestamp.from(created.expiresAt()));
            jdbc.update("""
                    INSERT INTO session_creation_requests
                    (client_id, idempotency_key, request_hash, response_json, http_status, expires_at)
                    VALUES (?, ?, ?, ?, 201, ?)
                    """, clientId, key, requestHash, toJson(created),
                    Timestamp.from(now.plus(properties.security().idempotencyTtl())));
            return created;
        });
    }

    public SessionView authenticate(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")
                || !authorization.substring(7).matches("[A-Za-z0-9_-]{43}")) {
            throw new ApiException(401, "AUTH_REQUIRED", "请先建立有效的学习会话");
        }
        String hash = sha256(authorization.substring(7));
        return transactions.execute(status -> authenticateToken(hash));
    }

    private SessionView authenticateToken(String hash) {
        var sessions = jdbc.query("""
                SELECT session_id, learner_id, display_name, expires_at, revoked
                FROM learner_session WHERE token_hash = ?
                """, (rs, row) -> new StoredSession(
                new SessionView(rs.getString("session_id"), rs.getString("learner_id"),
                        rs.getString("display_name"), rs.getTimestamp("expires_at").toInstant()),
                rs.getBoolean("revoked")), hash);
        if (sessions.isEmpty() || sessions.getFirst().revoked()) {
            throw new ApiException(401, "AUTH_REQUIRED", "学习会话无效或已退出");
        }
        var session = sessions.getFirst().view();
        Instant now = clock.instant();
        if (!session.expiresAt().isAfter(now)) {
            throw new ApiException(401, "SESSION_EXPIRED", "学习会话已过期，请重新建立");
        }
        Instant expiry = now.plus(properties.security().sessionTtl());
        int updated = jdbc.update("""
                UPDATE learner_session SET expires_at = CASE WHEN expires_at > ? THEN expires_at ELSE ? END
                WHERE session_id = ? AND revoked = false AND expires_at > ?
                """, Timestamp.from(expiry), Timestamp.from(expiry), session.sessionId(), Timestamp.from(now));
        if (updated != 1) {
            throw new ApiException(401, "AUTH_REQUIRED", "学习会话已失效");
        }
        // The update holds this row's lock through the read and commit. An older concurrent
        // request cannot shorten expiry, and the response contains the value actually stored.
        Instant actualExpiry = jdbc.queryForObject("SELECT expires_at FROM learner_session WHERE session_id = ?",
                (rs, row) -> rs.getTimestamp("expires_at").toInstant(), session.sessionId());
        return new SessionView(session.sessionId(), session.learnerId(), session.displayName(), actualExpiry);
    }

    public void revoke(SessionView session) {
        jdbc.update("UPDATE learner_session SET revoked = true WHERE session_id = ?", session.sessionId());
    }

    private static void validateId(String value, String field) {
        if (value == null || !value.matches("[A-Za-z0-9-]{8,64}")) {
            throw ApiException.invalid(field, "须为 8—64 位字母、数字或连字符");
        }
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot encode session data", error);
        }
    }

    private CreatedSession fromJson(String value) {
        try {
            return mapper.readValue(value, CreatedSession.class);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot read session replay", error);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private record Replay(String hash, String json) {}
    private record StoredSession(SessionView view, boolean revoked) {}
}
