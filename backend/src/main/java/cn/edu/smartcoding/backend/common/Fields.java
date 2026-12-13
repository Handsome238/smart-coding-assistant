package cn.edu.smartcoding.backend.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;

/** Strict boundary checks for flattened ContextRef and mode-dependent JSON fields. */
public final class Fields {
    private Fields() {}
    public static final String CONTEXT = "sourceType problemId problemVersion exerciseId exerciseVersion testVersion";

    public static void fields(JsonNode body, String required, String optional) {
        if (body == null || !body.isObject()) throw bad("body");
        var names = Arrays.asList((required + " " + optional).split(" "));
        body.fieldNames().forEachRemaining(k -> { if (!names.contains(k)) throw bad(k); });
        for (String k : required.split(" ")) if (!k.isEmpty() && !body.has(k)) throw bad(k);
    }
    public static void query(HttpServletRequest req, String names) {
        var allowed = Arrays.asList(names.split(" "));
        req.getParameterMap().forEach((k,v) -> {
            if (!allowed.contains(k) || v.length != 1 || v[0].isBlank()) throw bad(k);
        });
    }
    public static String str(JsonNode n, String k) {
        if (!n.path(k).isTextual()) throw bad(k);
        return n.get(k).textValue();
    }
    public static String id(String s) {
        if (s == null || !s.matches("[a-zA-Z0-9_-]{1,64}")) throw bad("id");
        return s;
    }
    public static long number(JsonNode n, String k, long min) {
        var value = n.path(k);
        if (!value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < min || value.longValue() > 9007199254740991L) throw bad(k);
        return value.longValue();
    }
    public static long decimal(String s, String k) {
        if (s == null || !s.matches("0|[1-9][0-9]{0,15}") || Long.parseLong(s) > 9007199254740991L) throw bad(k);
        return Long.parseLong(s);
    }
    public static ObjectNode select(JsonNode n, String names) {
        var out = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        for (String k : names.split(" ")) if (n.has(k)) out.set(k, n.get(k));
        return out;
    }
    public static ObjectNode context(JsonNode n) { return select(n, CONTEXT); }
    public static String uid(String prefix) { return prefix + "-" + UUID.randomUUID(); }
    public static ApiException bad(String k) { return ApiException.invalid(k, "请检查字段、类型及允许范围"); }
    public static ApiException missing() { return new ApiException(404,"RESOURCE_NOT_FOUND","资源不存在或无权访问"); }
    public static ApiException mismatch() { return new ApiException(409,"CONTEXT_MISMATCH","资源、入口或版本不一致"); }
    public static ApiException unsupported() { return new ApiException(409,"CAPABILITY_UNSUPPORTED","当前入口不支持该操作"); }
    public static String owner(HttpServletRequest req) { return RequestContext.session(req).learnerId(); }
    public static ApiResponse<ObjectNode> ok(HttpServletRequest req, ObjectNode body) {
        return ApiResponse.success(body, RequestContext.id(req));
    }
}
