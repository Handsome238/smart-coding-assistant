package cn.edu.smartcoding.backend.exercise;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.TreeMap;

/** JSON objects are unordered; array order and scalar values remain part of the request. */
final class ConfirmationRequestHash {
    private ConfirmationRequestHash() {}

    static String of(ObjectMapper mapper, ExerciseDtos.ConfirmRequest request) {
        try {
            byte[] bytes = mapper.writeValueAsBytes(sorted(mapper, mapper.valueToTree(request)));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException("Cannot hash confirmation request", error);
        }
    }

    private static JsonNode sorted(ObjectMapper mapper, JsonNode value) {
        if (value.isObject()) {
            var fields = new TreeMap<String, JsonNode>();
            value.fields().forEachRemaining(field -> fields.put(field.getKey(), field.getValue()));
            var result = mapper.createObjectNode();
            fields.forEach((key, item) -> result.set(key, sorted(mapper, item)));
            return result;
        }
        if (value.isArray()) {
            var result = mapper.createArrayNode();
            value.forEach(item -> result.add(sorted(mapper, item)));
            return result;
        }
        return value;
    }
}
