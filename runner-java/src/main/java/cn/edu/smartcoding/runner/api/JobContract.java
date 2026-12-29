package cn.edu.smartcoding.runner.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.lang.model.SourceVersion;

final class JobContract {
    static final List<String> CONTEXT = List.of("sourceType","problemId","problemVersion","exerciseId","exerciseVersion","testVersion");
    static final Set<String> TYPES = Set.of("int","long","boolean","String","int[]","long[]","String[]");

    static final class Invalid extends RuntimeException {
        final int status;
        Invalid(int status,String code) { super(code); this.status=status; }
    }
    static void require(boolean ok) {
        if (!ok) throw new Invalid(400,"VALIDATION_ERROR");
    }
    static boolean id(JsonNode n) { return n.isTextual() && n.asText().matches("[a-zA-Z0-9_-]{1,64}"); }
    static boolean name(JsonNode n) {
        return n.isTextual() && SourceVersion.isIdentifier(n.asText()) && !SourceVersion.isKeyword(n.asText());
    }
    private static boolean flag(JsonNode n,boolean expected) {
        return n.isBoolean() && n.booleanValue()==expected;
    }
    static Instant validate(ObjectNode j,String version) {
        for (String field:List.of("jobId","taskId","submissionId")) require(id(j.path(field)));
        require("attempt-1".equals(j.path("attemptId").asText()));
        if (!version.equals(j.path("runnerVersion").asText())) throw new Invalid(409,"VERSION_MISMATCH");
        String mode=j.path("mode").asText(), source=j.path("sourceType").asText();
        require(Set.of("COMPILE","RUN","TEST","TRACE").contains(mode));
        require(Set.of("FREE_CODE","CURATED","CUSTOM").contains(source));
        boolean trace=mode.equals("TRACE"), test=mode.equals("TEST"), single=trace||mode.equals("RUN");
        require((trace?"TRACE":"NORMAL").equals(j.path("resourceProfile").asText()));
        if (!"java".equals(j.path("language").asText())) throw new Invalid(422,"CAPABILITY_UNAVAILABLE");
        for (String field:CONTEXT) {
            if (field.equals("sourceType")) continue;
            boolean used=field.equals("testVersion") ? !source.equals("FREE_CODE")
                    : field.startsWith("exercise") ? source.equals("CUSTOM") : source.equals("CURATED");
            JsonNode value=j.path(field);
            require(!used ? value.isNull() : field.endsWith("Id") ? id(value)
                    : value.isIntegralNumber() && value.canConvertToLong() && value.longValue()>0);
        }
        Instant deadline;
        try { deadline=Instant.parse(j.path("deadlineAt").asText()); }
        catch (java.time.DateTimeException e) { throw new Invalid(400,"VALIDATION_ERROR"); }
        require(!deadline.isAfter(Instant.now().plusSeconds(125)));
        var code=j.path("sourceCode");
        byte[] bytes=code.asText().getBytes(StandardCharsets.UTF_8);
        require(code.isTextual() && bytes.length>0 && bytes.length<=65536);
        try {
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(j.path("codeHash").asText()))
                throw new Invalid(409,"HASH_MISMATCH");
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        var entry=j.path("entrySpec");
        boolean main="JAVA_MAIN".equals(entry.path("mode").asText());
        if (!main && !"JAVA_METHOD".equals(entry.path("mode").asText())) throw new Invalid(422,"CAPABILITY_UNAVAILABLE");
        var params=entry.path("parameters");
        require(params.isArray() && params.size()<=32 && name(entry.path("methodName")));
        require((main?"Main":"Solution").equals(entry.path("className").asText()));
        if (main) require("main".equals(entry.get("methodName").asText()) && params.size()==1 &&
                "String[]".equals(params.get(0).path("type").asText()) && "void".equals(entry.path("returnType").asText()));
        else require(TYPES.contains(entry.path("returnType").asText()));
        Set<String> names=new HashSet<>();
        for (var p:params) require(name(p.path("name")) && names.add(p.get("name").asText()) && TYPES.contains(p.path("type").asText()));
        require(single ? id(j.path("inputRef")) : j.path("inputRef").isNull() && j.path("input").isNull());
        if (single && !input(entry,j.path("input"),null)) throw new Invalid(422,"INPUT_INVALID");
        var options=j.path("traceOptions");
        if (trace) {
            require(id(options.path("traceId")));
            for (var limit:Map.of("maxEvents",800,"maxArrayElements",200,"maxStackDepth",32).entrySet()) {
                var n=options.path(limit.getKey());
                require(n.isInt() && n.asInt()>0 && n.asInt()<=limit.getValue());
            }
        } else require(options.isNull());
        if (test) validateSuite(j,entry,main);
        else require(j.path("testSuite").isNull() && j.path("testScope").isNull());
        return deadline;
    }

    private static void suite(boolean ok) {
        if (!ok) throw new Invalid(422,"TEST_SUITE_INVALID");
    }
    private static void validateSuite(ObjectNode j,JsonNode entry,boolean main) {
        var s=j.path("testSuite");
        var rows=s.path("cases");
        String scope=j.path("testScope").asText();
        boolean custom="CUSTOM".equals(j.path("sourceType").asText());
        suite(custom ? scope.equals("USER_TESTS") : "CURATED".equals(j.path("sourceType").asText()) && Set.of("SAMPLE","ALL").contains(scope));
        for (var key:CONTEXT) suite(j.path(key).equals(s.path(key)));
        suite(id(s.path("suiteId")) && rows.isArray() && !rows.isEmpty() && rows.size()<=30);
        var schema=s.path("inputSchema");
        suite(schema.path("properties").isObject() && "object".equals(schema.path("type").asText())
                && flag(schema.path("additionalProperties"),false) && schema.path("required").isArray());
        String out=main?"String":entry.path("returnType").asText();
        suite(schemaMatches(out,s.path("outputSchema")));
        Set<String> ids=new HashSet<>();
        int eligible=0;
        for (var row:rows) {
            suite(id(row.path("caseId")) && ids.add(row.get("caseId").asText()));
            boolean hidden="HIDDEN".equals(row.path("visibility").asText());
            suite(hidden ? scope.equals("ALL") && row.path("inputRef").isNull()
                    : "PUBLIC".equals(row.path("visibility").asText()) && id(row.path("inputRef")));
            suite(input(entry,row.path("input"),schema));
            var cmp=row.path("comparator");
            suite((main?"EXACT_TEXT":"EXACT_JSON").equals(cmp.path("type").asText())
                    && cmp.path("ignoreOneFinalNewline").isBoolean() && (main || !cmp.get("ignoreOneFinalNewline").asBoolean()));
            boolean compare=row.path("expectedProvided").asBoolean();
            suite(flag(row.path("expectedProvided"),compare) && flag(row.path("comparisonEligible"),compare));
            if (compare) {
                eligible++;
                suite(valid(out,row.path("expected"),s.path("outputSchema")));
                String origin=row.path("expectedSource").asText();
                suite(custom ? Set.of("USER","MODEL_SUGGESTED").contains(origin) : origin.equals("REVIEWED_REFERENCE"));
                suite((custom?"USER_CONFIRMED":"REVIEWED").equals(row.path("verificationStatus").asText()));
            } else suite(custom && row.path("expected").isNull() && row.path("expectedSource").isNull()
                    && "UNVERIFIED".equals(row.path("verificationStatus").asText()));
        }
        suite(eligible>0);
    }

    private static boolean input(JsonNode e,JsonNode input,JsonNode schema) {
        boolean main="JAVA_MAIN".equals(e.path("mode").asText());
        if (!input.isObject() || input.size()!=(main?1:e.get("parameters").size())
                || input.toString().getBytes(StandardCharsets.UTF_8).length>16384) return false;
        Set<String> required=new HashSet<>();
        if (schema!=null) {
            schema.path("required").forEach(v->required.add(v.asText()));
            if (required.size()!=input.size() || schema.path("properties").size()!=input.size()) return false;
        }
        for (var p:e.get("parameters")) {
            String key=main?"stdin":p.get("name").asText();
            String type=main?"String":p.get("type").asText();
            var rule=schema==null?null:schema.path("properties").path(key);
            if (rule!=null && (!required.contains(key) || !schemaMatches(type,rule))) return false;
            if (!valid(type,input.path(key),rule)) return false;
        }
        return true;
    }
    static boolean schemaMatches(String type,JsonNode schema) {
        String kind=schema.path("type").asText();
        return switch(type) {
            case "boolean" -> kind.equals("boolean");
            case "int" -> kind.equals("integer");
            case "String" -> kind.equals("string");
            case "long" -> kind.equals("string") && "^-?(0|[1-9][0-9]*)$".equals(schema.path("pattern").asText());
            default -> type.endsWith("[]") && kind.equals("array") && schemaMatches(type.substring(0,type.length()-2),schema.path("items"));
        };
    }
    static boolean valid(String type,JsonNode v,JsonNode schema) {
        if (type.endsWith("[]")) {
            if (!v.isArray() || !range(v.size(),schema,"minItems","maxItems")) return false;
            for (var item:v) if (!valid(type.substring(0,type.length()-2),item,schema==null?null:schema.path("items"))) return false;
            return true;
        }
        return switch(type) {
            case "int" -> v.isInt() && range(v.intValue(),schema,"minimum","maximum");
            case "String" -> v.isTextual() && range(v.asText().codePointCount(0,v.asText().length()),schema,"minLength","maxLength");
            case "boolean" -> v.isBoolean();
            case "long" -> {
                if (!v.isTextual() || !v.asText().matches("-?(0|[1-9][0-9]{0,18})")) yield false;
                try { Long.parseLong(v.asText()); yield true; } catch(NumberFormatException e) { yield false; }
            }
            default -> false;
        };
    }
    private static boolean range(int n,JsonNode schema,String low,String high) {
        return schema==null || n>=schema.path(low).asLong(Long.MIN_VALUE) && n<=schema.path(high).asLong(Long.MAX_VALUE);
    }
}
