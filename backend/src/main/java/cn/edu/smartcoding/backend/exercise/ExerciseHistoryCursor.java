package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** A history cursor is bound to a learner, exercise, page size and the history endpoint. */
@Component
public class ExerciseHistoryCursor {
    private static final String PURPOSE = "EXERCISE_HISTORY";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private final ObjectMapper mapper;
    private final byte[] key;

    public ExerciseHistoryCursor(ObjectMapper mapper,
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

    public record Anchor(Instant createdAt, String historyId) {}
    private record Payload(int version, String purpose, String owner, String exerciseId, int limit,
                           Instant createdAt, String historyId) {}

    public String encode(String owner, String exerciseId, int limit, Anchor anchor) {
        try {
            byte[] payload = mapper.writeValueAsBytes(new Payload(1, PURPOSE, owner, exerciseId, limit,
                    anchor.createdAt(), anchor.historyId()));
            return ENCODER.encodeToString(payload) + "." + ENCODER.encodeToString(sign(payload));
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot encode history cursor", error);
        }
    }

    public Anchor decode(String owner, String exerciseId, int limit, String cursor) {
        if (cursor == null) return null;
        try {
            if (cursor.isBlank() || cursor.length() > 2048) throw new IllegalArgumentException();
            String[] parts = cursor.split("\\.", -1);
            if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9_-]+")
                    || !parts[1].matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException();
            byte[] payload = DECODER.decode(parts[0]);
            byte[] signature = DECODER.decode(parts[1]);
            if (!ENCODER.encodeToString(payload).equals(parts[0])
                    || !ENCODER.encodeToString(signature).equals(parts[1])
                    || !MessageDigest.isEqual(sign(payload), signature)) throw new IllegalArgumentException();
            Payload value = mapper.readValue(payload, Payload.class);
            if (value.version() != 1 || !PURPOSE.equals(value.purpose()) || !owner.equals(value.owner())
                    || !exerciseId.equals(value.exerciseId()) || limit != value.limit()
                    || value.createdAt() == null || value.historyId() == null
                    || !value.historyId().matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException();
            return new Anchor(value.createdAt(), value.historyId());
        } catch (java.io.IOException | IllegalArgumentException error) {
            throw ApiException.invalid("cursor", "历史游标已失效或与当前档案、练习和分页大小不符，请从第一页查询");
        }
    }

    private byte[] sign(byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (java.security.GeneralSecurityException error) {
            throw new IllegalStateException("Cannot sign history cursor", error);
        }
    }
}
