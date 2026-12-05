package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Signed keyset cursor; neither SQL nor resource authorization comes from the client. */
@Component
public class ExerciseCursor {
    private final ObjectMapper mapper;
    private final byte[] key;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public ExerciseCursor(ObjectMapper mapper,
                          @Value("${app.pagination.cursor-signing-key:}") String configuredKey) {
        this.mapper = mapper;
        if (configuredKey.isBlank()) {
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        } else {
            key = configuredKey.getBytes(StandardCharsets.UTF_8);
            if (key.length < 32) throw new IllegalArgumentException("CURSOR_SIGNING_KEY must have at least 32 bytes");
        }
    }

    public record Anchor(Instant lastPracticedAt, Instant updatedAt, String exerciseId) {}
    private record Payload(int version, String owner, String status, String q, int limit,
                           Instant lastPracticedAt, Instant updatedAt, String exerciseId) {}

    public String encode(String owner, ExerciseQuery.ListQuery query, Anchor anchor) {
        try {
            byte[] payload = mapper.writeValueAsBytes(new Payload(1, owner, query.status(), query.q(),
                    query.limit(), anchor.lastPracticedAt(), anchor.updatedAt(), anchor.exerciseId()));
            return ENCODER.encodeToString(payload) + "." + ENCODER.encodeToString(sign(payload));
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot encode list cursor", error);
        }
    }

    public Anchor decode(String owner, ExerciseQuery.ListQuery query) {
        if (query.cursor() == null) return null;
        try {
            String[] parts = query.cursor().split("\\.", -1);
            if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9_-]+")
                    || !parts[1].matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException();
            byte[] payload = DECODER.decode(parts[0]);
            byte[] signature = DECODER.decode(parts[1]);
            if (!ENCODER.encodeToString(signature).equals(parts[1])
                    || !MessageDigest.isEqual(sign(payload), signature)) throw new IllegalArgumentException();
            Payload value = mapper.readValue(payload, Payload.class);
            if (value.version() != 1 || !owner.equals(value.owner()) || query.limit() != value.limit()
                    || !Objects.equals(query.status(), value.status()) || !Objects.equals(query.q(), value.q())
                    || value.updatedAt() == null || value.exerciseId() == null
                    || !value.exerciseId().matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException();
            return new Anchor(value.lastPracticedAt(), value.updatedAt(), value.exerciseId());
        } catch (java.io.IOException | IllegalArgumentException error) {
            throw ApiException.invalid("cursor", "游标已失效或与当前档案、筛选和分页大小不符，请从第一页查询");
        }
    }

    private byte[] sign(byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (java.security.GeneralSecurityException error) {
            throw new IllegalStateException("Cannot sign list cursor", error);
        }
    }
}
