package cn.edu.smartcoding.backend.session;

import java.time.Instant;

public record CreatedSession(String sessionId, String learnerId, String displayName,
                             String accessToken, Instant expiresAt) {}
