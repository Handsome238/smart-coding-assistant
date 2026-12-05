package cn.edu.smartcoding.backend.session;

import java.time.Instant;

public record SessionView(String sessionId, String learnerId, String displayName, Instant expiresAt) {}
