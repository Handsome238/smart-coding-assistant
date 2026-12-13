package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.common.ApiResponse;
import cn.edu.smartcoding.backend.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Checks user data against the fixed schema subset; it never computes an expected answer. */
@Component
public class ExerciseTestCaseValidator {
    private final AppProperties properties;
    private final ObjectMapper mapper;

    public ExerciseTestCaseValidator(AppProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
    }

    public List<ExerciseTestCases.Stored> validate(ExerciseDefinition definition,
            List<ExerciseTestCases.Write> writes, List<ExerciseTestCases.Stored> previousCases) {
        return validate(definition, writes, previousCases, "initialTests");
    }

    public List<ExerciseTestCases.Stored> validate(ExerciseDefinition definition,
            List<ExerciseTestCases.Write> writes, List<ExerciseTestCases.Stored> previousCases, String fieldName) {
        return validate(definition,writes,previousCases,fieldName,Map.of());
    }
    public List<ExerciseTestCases.Stored> validate(ExerciseDefinition definition,
            List<ExerciseTestCases.Write> writes, List<ExerciseTestCases.Stored> previousCases,
            String fieldName, Map<String,JsonNode> suggestions) {
        if (definition == null) throw ApiException.invalid("definition", "确认测试前必须提供完整题意定义");
        new ExerciseDefinitionValidator().validate(definition);
        if (writes == null) throw ApiException.invalid(fieldName, "必须提供测试数组，可以为空数组");
        if (writes.size() > properties.limits().userCases()) throw oversized(fieldName, "测试条数超过上限");

        Map<String, ExerciseTestCases.Stored> previous = new HashMap<>();
        if (previousCases != null) {
            for (var old : previousCases) {
                if (previous.put(old.caseId(), old) != null) throw new IllegalStateException("Duplicate stored case id");
            }
        }
        var stored = new ArrayList<ExerciseTestCases.Stored>();
        var used = new HashSet<String>();
        boolean main = definition.entrySpec().mode().equals("JAVA_MAIN");
        for (int index = 0; index < writes.size(); index++) {
            var write = writes.get(index);
            String field = fieldName + "[" + index + "]";
            if (write == null) throw ApiException.invalid(field, "用例不能为 null");
            ExerciseTestCases.Stored old = null;
            String id = write.caseId();
            if (id != null) {
                if (!id.matches("[A-Za-z0-9_-]{1,64}") || !previous.containsKey(id)) {
                    throw ApiException.invalid(field + ".caseId", "只能引用当前基线测试集已有的用例");
                }
                old = previous.get(id);
            } else {
                id = "uc-" + UUID.randomUUID();
            }
            if (!used.add(id)) throw ApiException.invalid(field + ".caseId", "同一测试集中用例编号不能重复");
            if (write.suggestionId() != null && !suggestions.containsKey(write.suggestionId())) {
                throw new ApiException(403, "FEATURE_DISABLED", "模型测试建议尚未接入，不能引用 suggestionId");
            }
            if (write.expectedProvided() == null || write.userConfirmed() == null) {
                throw ApiException.invalid(field, "expectedProvided 与 userConfirmed 必须为布尔值");
            }
            validateComparator(write.comparator(), main, field + ".comparator");
            if (write.input() == null || !write.input().isObject()) {
                throw inputInvalid(field + ".input", "输入必须是具名参数对象");
            }
            if (serializedBytes(write.input()) > properties.limits().inputBytes()) {
                throw oversized(field + ".input", "单条输入超过字节上限");
            }
            validateInput(definition, write.input(), field + ".input", main);
            JsonNode expected = write.expected() == null ? NullNode.getInstance() : write.expected();
            if (write.expectedProvided()) {
                if (expected.isNull()) throw ApiException.invalid(field + ".expected", "有期望时必须提供非空的期望值");
                if (!write.userConfirmed()) {
                    throw ApiException.invalid(field + ".userConfirmed", "期望输出须经用户明确确认");
                }
                if (expected.isTextual()
                        && expected.textValue().getBytes(StandardCharsets.UTF_8).length > properties.limits().outputBytes()) {
                    throw oversized(field + ".expected", "文本期望超过字节上限");
                }
                value(expected, main ? "String" : definition.entrySpec().returnType(),
                        definition.outputSchema(), field + ".expected");
            } else if (!expected.isNull()) {
                throw ApiException.invalid(field + ".expected", "观察用例的 expected 必须为 null");
            }

            boolean unchanged = old != null && old.expectedProvided() == write.expectedProvided()
                    && Objects.equals(old.input(), write.input()) && Objects.equals(old.expected(), expected);
            String source = write.expectedProvided() ? "USER" : null;
            String suggestion = write.suggestionId();
            if (suggestion != null) {
                var original = suggestions.get(suggestion);
                if (!Objects.equals(original.get("input"),write.input()) || !Objects.equals(original.get("expected"),expected)
                        || original.path("expectedProvided").asBoolean()!=write.expectedProvided()
                        || (unchanged && !suggestion.equals(old.suggestionId()))) {
                    throw ApiException.invalid(field+".suggestionId","建议与保存的测试内容或历史来源不符");
                }
                if (write.expectedProvided()) source = "MODEL_SUGGESTED";
            }
            if (unchanged) {
                source = write.expectedProvided() ? old.expectedSource() : null;
                suggestion = old.suggestionId();
                if (write.expectedProvided() && (source == null || !Set.of("USER", "MODEL_SUGGESTED").contains(source))) {
                    throw new IllegalStateException("Invalid source in personal test snapshot");
                }
            }
            stored.add(new ExerciseTestCases.Stored(id, write.input().deepCopy(), write.expectedProvided(),
                    expected.deepCopy(), source, write.expectedProvided() ? "USER_CONFIRMED" : "UNVERIFIED",
                    write.comparator(), write.expectedProvided(), suggestion));
        }
        return List.copyOf(stored);
    }

    public void checkInput(ExerciseDefinition.EntrySpec entry, ExerciseDefinition definition, JsonNode input) {
        if (input == null || !input.isObject()) throw inputInvalid("value", "输入必须是对象");
        if (serializedBytes(input) > properties.limits().inputBytes()) throw oversized("value", "输入超过限制");
        if (definition != null) {
            validateInput(definition, input, "value", "JAVA_MAIN".equals(entry.mode()));
            return;
        }
        var types = new ExerciseDefinitionValidator().entryTypes(entry);
        if (types.size() != input.size()) throw inputInvalid("value", "参数数量不符");
        var empty = mapper.createObjectNode();
        empty.putObject("items");
        types.forEach((name,type) -> value(input.get(name), type, empty, "value." + name));
    }

    private void validateInput(ExerciseDefinition definition, JsonNode input, String field, boolean main) {
        JsonNode schemas = definition.inputSchema().get("properties");
        Set<String> expectedNames = new HashSet<>();
        schemas.fieldNames().forEachRemaining(expectedNames::add);
        Set<String> actualNames = new HashSet<>();
        input.fieldNames().forEachRemaining(actualNames::add);
        if (!actualNames.equals(expectedNames)) {
            throw inputInvalid(field, "输入必须包含全部约定参数且不能有额外字段");
        }
        if (main) {
            value(input.get("stdin"), "String", schemas.get("stdin"), field + ".stdin");
        } else {
            for (var parameter : definition.entrySpec().parameters()) {
                value(input.get(parameter.name()), parameter.type(), schemas.get(parameter.name()), field + "." + parameter.name());
            }
        }
    }

    private void validateComparator(ExerciseTestCases.Comparator comparator, boolean main, String field) {
        if (comparator == null || comparator.ignoreOneFinalNewline() == null
                || !(main ? "EXACT_TEXT" : "EXACT_JSON").equals(comparator.type())) {
            throw ApiException.invalid(field, "比较器必须与 Java 入口匹配，且明确末尾换行选项");
        }
        if (!main && comparator.ignoreOneFinalNewline()) {
            throw ApiException.invalid(field + ".ignoreOneFinalNewline", "方法入口的此选项必须为 false");
        }
    }

    private void value(JsonNode node, String javaType, JsonNode schema, String field) {
        if (node == null || node.isNull()) throw inputInvalid(field, "值不能为 null");
        if (javaType.endsWith("[]")) {
            if (!node.isArray()) throw inputInvalid(field, "必须是一维数组");
            bounds(BigInteger.valueOf(node.size()), schema, "minItems", "maxItems", field);
            for (int i = 0; i < node.size(); i++) {
                value(node.get(i), javaType.substring(0, javaType.length() - 2), schema.get("items"), field + "[" + i + "]");
            }
            return;
        }
        switch (javaType) {
            case "int" -> {
                if (!node.isIntegralNumber() || !node.canConvertToInt()) throw inputInvalid(field, "必须是 Java int 范围内的整数");
                bounds(node.bigIntegerValue(), schema, "minimum", "maximum", field);
            }
            case "long" -> {
                if (!node.isTextual() || !node.textValue().matches("-?(0|[1-9][0-9]*)")) {
                    throw inputInvalid(field, "long 必须使用约定十进制字符串");
                }
                try { Long.parseLong(node.textValue()); }
                catch (NumberFormatException error) { throw inputInvalid(field, "超出 Java long 范围"); }
            }
            case "boolean" -> {
                if (!node.isBoolean()) throw inputInvalid(field, "必须是布尔值");
            }
            case "String" -> {
                if (!node.isTextual()) throw inputInvalid(field, "必须是字符串");
                String text = node.textValue();
                bounds(BigInteger.valueOf(text.codePointCount(0, text.length())), schema, "minLength", "maxLength", field);
            }
            default -> throw inputInvalid(field, "类型不在约定范围内");
        }
    }

    private void bounds(BigInteger actual, JsonNode schema, String minimum, String maximum, String field) {
        if ((schema.has(minimum) && actual.compareTo(schema.get(minimum).bigIntegerValue()) < 0)
                || (schema.has(maximum) && actual.compareTo(schema.get(maximum).bigIntegerValue()) > 0)) {
            throw inputInvalid(field, "数值、长度或元素数量不满足题目约束");
        }
    }

    private int serializedBytes(JsonNode node) {
        try { return mapper.writeValueAsBytes(node).length; }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot encode test input", error); }
    }
    private ApiException inputInvalid(String field, String reason) {
        return new ApiException(400, "INPUT_INVALID", "测试数据不符合题意定义", false,
                List.of(new ApiResponse.FieldError(field, reason)));
    }
    private ApiException oversized(String field, String reason) {
        return new ApiException(413, "PAYLOAD_TOO_LARGE", reason, false,
                List.of(new ApiResponse.FieldError(field, reason)));
    }
}
