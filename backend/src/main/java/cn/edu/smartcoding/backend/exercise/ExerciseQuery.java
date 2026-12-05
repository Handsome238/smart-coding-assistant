package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import java.util.Set;
import org.springframework.util.MultiValueMap;

/** Parse query parameters explicitly so unknown and repeated fields cannot be ignored. */
public final class ExerciseQuery {
    private ExerciseQuery() {}
    public record ListQuery(String cursor, int limit, String status, String q) {}
    public record Versions(Long exerciseVersion, Long testVersion) {}
    public record HistoryQuery(String cursor, int limit) {}

    public static HistoryQuery history(MultiValueMap<String, String> query) {
        allowed(query, Set.of("cursor", "limit"));
        var parsed = list(query);
        return new HistoryQuery(parsed.cursor(), parsed.limit());
    }

    public static ListQuery list(MultiValueMap<String, String> query) {
        allowed(query, Set.of("cursor", "limit", "status", "q"));
        int limit = 20;
        if (query.containsKey("limit")) {
            long number = positiveInteger(query.getFirst("limit"), "limit");
            if (number > 100) throw ApiException.invalid("limit", "范围为 1—100");
            limit = (int) number;
        }
        String status = query.getFirst("status");
        if (query.containsKey("status") && !Set.of("DRAFT", "CONFIRMED").contains(status)) {
            throw ApiException.invalid("status", "只能为 DRAFT 或 CONFIRMED");
        }
        String q = query.getFirst("q");
        if (query.containsKey("q") && (q == null || q.isBlank()
                || q.codePointCount(0, q.length()) > 100)) {
            throw ApiException.invalid("q", "标题查询须为 1—100 个字符");
        }
        String cursor = query.getFirst("cursor");
        if (query.containsKey("cursor") && (cursor == null || cursor.isBlank() || cursor.length() > 2048)) {
            throw ApiException.invalid("cursor", "游标格式不合法，请从第一页重新查询");
        }
        return new ListQuery(cursor, limit, status, q);
    }

    public static Versions versions(MultiValueMap<String, String> query) {
        allowed(query, Set.of("exerciseVersion", "testVersion"));
        if (query.isEmpty()) return new Versions(null, null);
        if (!query.containsKey("exerciseVersion") || !query.containsKey("testVersion")) {
            throw ApiException.invalid("exerciseVersion", "题意版本与测试版本须一起提供");
        }
        return new Versions(positiveInteger(query.getFirst("exerciseVersion"), "exerciseVersion"),
                positiveInteger(query.getFirst("testVersion"), "testVersion"));
    }

    public static void none(MultiValueMap<String, String> query) { allowed(query, Set.of()); }

    private static void allowed(MultiValueMap<String, String> query, Set<String> fields) {
        query.forEach((name, values) -> {
            if (!fields.contains(name) || values.size() != 1) {
                throw ApiException.invalid(name, "未知查询参数或同名参数重复");
            }
        });
    }

    private static long positiveInteger(String value, String field) {
        try {
            if (value == null || !value.matches("[0-9]{1,16}")) throw new NumberFormatException();
            long number = Long.parseLong(value);
            if (number < 1 || number > 9_007_199_254_740_991L) throw new NumberFormatException();
            return number;
        } catch (NumberFormatException error) {
            throw ApiException.invalid(field, "须为正的安全整数");
        }
    }
}
