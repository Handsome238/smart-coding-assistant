package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.lang.model.SourceVersion;
import org.springframework.stereotype.Component;

/** Validates the deliberately small schema language, without executing code or model output. */
@Component
public class ExerciseDefinitionValidator {
    private static final Set<String> METHOD_TYPES =
            Set.of("int", "long", "boolean", "String", "int[]", "long[]", "String[]");
    private static final String LONG_PATTERN = "^-?(0|[1-9][0-9]*)$";
    private static final BigInteger MAX_SAFE_INTEGER = BigInteger.valueOf(9_007_199_254_740_991L);

    public void validate(ExerciseDefinition definition) {
        if (definition == null) {
            return;
        }
        text(definition.title(), "definition.title", 100);
        text(definition.statement(), "definition.statement", 20_000);
        if (definition.constraints() == null) {
            throw invalid("constraints", "必须是字符串数组，可以为空数组");
        }
        for (int i = 0; i < definition.constraints().size(); i++) {
            String constraint = definition.constraints().get(i);
            if (constraint == null || constraint.isBlank()) {
                throw invalid("constraints[" + i + "]", "约束须为非空文字");
            }
        }
        if (definition.constraintsConfirmed() == null) {
            throw invalid("constraintsConfirmed", "必须是布尔值");
        }
        if (definition.constraintSchema() != null && !definition.constraintSchema().isNull()) {
            throw invalid("constraintSchema", "个人练习的 constraintSchema 必须为 null");
        }

        var types = entryTypes(definition.entrySpec());
        inputSchema(definition.inputSchema(), types);
        var entry = definition.entrySpec();
        valueSchema(definition.outputSchema(), "JAVA_MAIN".equals(entry.mode()) ? "String" : entry.returnType(), "outputSchema");
    }

    public Map<String,String> entryTypes(ExerciseDefinition.EntrySpec entry) {
        if (entry == null || entry.parameters() == null) {
            throw invalid("entrySpec", "必须提供完整入口与参数数组");
        }
        Map<String, String> inputTypes = new LinkedHashMap<>();
        if ("JAVA_MAIN".equals(entry.mode())) {
            if (!"Main".equals(entry.className()) || !"main".equals(entry.methodName())
                    || !"void".equals(entry.returnType()) || entry.parameters().size() != 1
                    || entry.parameters().getFirst() == null
                    || !"args".equals(entry.parameters().getFirst().name())
                    || !"String[]".equals(entry.parameters().getFirst().type())) {
                throw invalid("entrySpec", "完整程序入口必须为 Main.main(String[] args):void");
            }
            inputTypes.put("stdin", "String");
        } else if ("JAVA_METHOD".equals(entry.mode())) {
            if (!"Solution".equals(entry.className())) {
                throw invalid("entrySpec.className", "约定方法必须位于 Solution 类");
            }
            identifier(entry.methodName(), "entrySpec.methodName");
            for (int i = 0; i < entry.parameters().size(); i++) {
                var parameter = entry.parameters().get(i);
                String field = "entrySpec.parameters[" + i + "]";
                if (parameter == null) {
                    throw invalid(field, "参数不能为 null");
                }
                identifier(parameter.name(), field + ".name");
                methodType(parameter.type(), field + ".type");
                if (inputTypes.putIfAbsent(parameter.name(), parameter.type()) != null) {
                    throw invalid(field + ".name", "参数名称不能重复");
                }
            }
            methodType(entry.returnType(), "entrySpec.returnType");
        } else {
            throw invalid("entrySpec.mode", "个人练习只支持 JAVA_MAIN 或 JAVA_METHOD");
        }
        return inputTypes;
    }

    private void inputSchema(JsonNode schema, Map<String, String> inputTypes) {
        String field = "inputSchema";
        fields(schema, field, Set.of("type", "properties", "required", "additionalProperties"),
                Set.of("type", "properties", "required", "additionalProperties"));
        literal(schema.get("type"), "object", field + ".type");
        JsonNode properties = schema.get("properties");
        if (!properties.isObject() || !names(properties).equals(inputTypes.keySet())) {
            throw invalid(field + ".properties", "属性名称须与入口参数完全一致");
        }
        JsonNode required = schema.get("required");
        if (!required.isArray()) {
            throw invalid(field + ".required", "必须是参数名称数组");
        }
        Set<String> requiredNames = new HashSet<>();
        for (JsonNode name : required) {
            if (!name.isTextual() || !requiredNames.add(name.textValue())) {
                throw invalid(field + ".required", "名称须为字符串且不能重复");
            }
        }
        if (!requiredNames.equals(inputTypes.keySet())) {
            throw invalid(field + ".required", "须包含且仅包含全部参数");
        }
        JsonNode extras = schema.get("additionalProperties");
        if (!extras.isBoolean() || extras.booleanValue()) {
            throw invalid(field + ".additionalProperties", "必须为 false");
        }
        inputTypes.forEach((name, type) -> valueSchema(properties.get(name), type, field + ".properties." + name));
    }

    private void valueSchema(JsonNode schema, String javaType, String field) {
        if (javaType.endsWith("[]")) {
            fields(schema, field, Set.of("type", "items", "minItems", "maxItems"), Set.of("type", "items"));
            literal(schema.get("type"), "array", field + ".type");
            nonnegativeBounds(schema, "minItems", "maxItems", field);
            valueSchema(schema.get("items"), javaType.substring(0, javaType.length() - 2), field + ".items");
            return;
        }
        switch (javaType) {
            case "int" -> {
                fields(schema, field, Set.of("type", "minimum", "maximum"), Set.of("type"));
                literal(schema.get("type"), "integer", field + ".type");
                BigInteger min = integerBound(schema, "minimum", field,
                        BigInteger.valueOf(Integer.MIN_VALUE), BigInteger.valueOf(Integer.MAX_VALUE));
                BigInteger max = integerBound(schema, "maximum", field,
                        BigInteger.valueOf(Integer.MIN_VALUE), BigInteger.valueOf(Integer.MAX_VALUE));
                ordered(min, max, field);
            }
            case "long" -> {
                fields(schema, field, Set.of("type", "pattern"), Set.of("type", "pattern"));
                literal(schema.get("type"), "string", field + ".type");
                literal(schema.get("pattern"), LONG_PATTERN, field + ".pattern");
            }
            case "boolean" -> {
                fields(schema, field, Set.of("type"), Set.of("type"));
                literal(schema.get("type"), "boolean", field + ".type");
            }
            case "String" -> {
                fields(schema, field, Set.of("type", "minLength", "maxLength"), Set.of("type"));
                literal(schema.get("type"), "string", field + ".type");
                nonnegativeBounds(schema, "minLength", "maxLength", field);
            }
            default -> throw invalid(field, "类型不在当前支持范围内");
        }
    }

    private void nonnegativeBounds(JsonNode schema, String minimum, String maximum, String field) {
        BigInteger min = integerBound(schema, minimum, field, BigInteger.ZERO, MAX_SAFE_INTEGER);
        BigInteger max = integerBound(schema, maximum, field, BigInteger.ZERO, MAX_SAFE_INTEGER);
        ordered(min, max, field);
    }

    private BigInteger integerBound(JsonNode schema, String key, String field,
                                    BigInteger lower, BigInteger upper) {
        if (!schema.has(key)) {
            return null;
        }
        JsonNode node = schema.get(key);
        if (!node.isIntegralNumber() || node.bigIntegerValue().compareTo(lower) < 0
                || node.bigIntegerValue().compareTo(upper) > 0) {
            throw invalid(field + "." + key, "须为允许范围内的整数");
        }
        return node.bigIntegerValue();
    }

    private void ordered(BigInteger minimum, BigInteger maximum, String field) {
        if (minimum != null && maximum != null && minimum.compareTo(maximum) > 0) {
            throw invalid(field, "下界不能大于上界");
        }
    }

    private void fields(JsonNode schema, String field, Set<String> allowed, Set<String> required) {
        if (schema == null || !schema.isObject()) {
            throw invalid(field, "必须为受支持的 Schema 对象");
        }
        Set<String> actual = names(schema);
        if (!allowed.containsAll(actual) || !actual.containsAll(required)) {
            throw invalid(field, "包含未支持的关键字或缺少必填关键字");
        }
    }

    private Set<String> names(JsonNode object) {
        Set<String> result = new HashSet<>();
        object.fieldNames().forEachRemaining(result::add);
        return result;
    }

    private void literal(JsonNode node, String expected, String field) {
        if (node == null || !node.isTextual() || !expected.equals(node.textValue())) {
            throw invalid(field, "必须为 " + expected);
        }
    }

    private void methodType(String type, String field) {
        if (type == null || !METHOD_TYPES.contains(type)) {
            throw invalid(field, "仅支持约定的基础类型和一维数组");
        }
    }

    private void identifier(String value, String field) {
        if (value == null || !SourceVersion.isIdentifier(value)
                || SourceVersion.isKeyword(value, SourceVersion.RELEASE_21)
                || value.codePoints().anyMatch(Character::isIdentifierIgnorable)) {
            throw invalid(field, "必须为非关键字的 Java 标识符，且不能含不可见控制字符");
        }
    }

    private void text(String value, String field, int maximum) {
        if (value == null || value.isBlank()) {
            throw ApiException.invalid(field, "不能为空");
        }
        if (value.codePointCount(0, value.length()) > maximum) {
            throw new ApiException(413, "PAYLOAD_TOO_LARGE", "题目文字超过允许长度");
        }
    }

    private ApiException invalid(String field, String message) {
        return ApiException.invalid("definition." + field, message);
    }
}
