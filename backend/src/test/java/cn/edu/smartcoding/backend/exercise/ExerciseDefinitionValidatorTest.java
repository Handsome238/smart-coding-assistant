package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExerciseDefinitionValidatorTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ExerciseDefinitionValidator validator = new ExerciseDefinitionValidator();

    @Test
    void acceptsUnstructuredDraftAndDocumentedMethodDefinition() throws Exception {
        validator.validate(null);
        validator.validate(method("int[]", "int", "{\"type\":\"array\",\"items\":{\"type\":\"integer\",\"minimum\":-1000,\"maximum\":1000},\"minItems\":0,\"maxItems\":200}",
                "{\"type\":\"integer\",\"minimum\":0,\"maximum\":20100}"));
        var incompleteConfirmation = definition();
        assertThat(incompleteConfirmation.constraintsConfirmed()).isFalse();
        validator.validate(incompleteConfirmation);
    }

    @Test
    void supportsEveryAllowedMethodValueTypeAndZeroParameterMethods() throws Exception {
        for (String[] type : List.of(
                new String[]{"int", "{\"type\":\"integer\"}"},
                new String[]{"long", "{\"type\":\"string\",\"pattern\":\"^-?(0|[1-9][0-9]*)$\"}"},
                new String[]{"boolean", "{\"type\":\"boolean\"}"},
                new String[]{"String", "{\"type\":\"string\",\"minLength\":0,\"maxLength\":100}"},
                new String[]{"int[]", "{\"type\":\"array\",\"items\":{\"type\":\"integer\"}}"},
                new String[]{"long[]", "{\"type\":\"array\",\"items\":{\"type\":\"string\",\"pattern\":\"^-?(0|[1-9][0-9]*)$\"}}"},
                new String[]{"String[]", "{\"type\":\"array\",\"items\":{\"type\":\"string\"}}"})) {
            validator.validate(method(type[0], type[0], type[1], type[1]));
        }
        validator.validate(new ExerciseDefinition("常量", "返回固定整数", new ExerciseDefinition.EntrySpec(
                "JAVA_METHOD", "Solution", "answer", List.of(), "int"),
                json("{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}"),
                json("{\"type\":\"integer\"}"), List.of(), false, null));
    }

    @Test
    void mainUsesStdinAndStdoutInsteadOfTheJavaArgsParameter() throws Exception {
        var main = new ExerciseDefinition("输入输出", "读取并输出文本", new ExerciseDefinition.EntrySpec(
                "JAVA_MAIN", "Main", "main", List.of(new ExerciseDefinition.Parameter("args", "String[]")), "void"),
                json("{\"type\":\"object\",\"properties\":{\"stdin\":{\"type\":\"string\"}},\"required\":[\"stdin\"],\"additionalProperties\":false}"),
                json("{\"type\":\"string\"}"), List.of(), false, null);
        validator.validate(main);
        ObjectNode invalidInput = (ObjectNode) main.inputSchema().deepCopy();
        ((ObjectNode) invalidInput.get("properties")).set("args", invalidInput.get("properties").get("stdin"));
        rejects(new ExerciseDefinition(main.title(), main.statement(), main.entrySpec(), invalidInput,
                main.outputSchema(), main.constraints(), main.constraintsConfirmed(), null));
        rejects(withEntry(main, new ExerciseDefinition.EntrySpec("JAVA_MAIN", "Main", "main", List.of(), "void")));
        rejects(withEntry(main, new ExerciseDefinition.EntrySpec("JAVA_MAIN", "Other", "main",
                main.entrySpec().parameters(), "void")));
    }

    @Test
    void rejectsWrongSchemaTypesUnknownKeywordsAndNestedValues() throws Exception {
        for (String schema : List.of(
                "null", "true", "{}", "{\"type\":\"integer\",\"$ref\":\"https://example.invalid/schema\"}",
                "{\"type\":\"integer\",\"enum\":[1]}",
                "{\"type\":\"integer\",\"minLength\":1}",
                "{\"type\":\"integer\",\"oneOf\":[]}",
                "{\"type\":\"string\"}")) {
            rejects(method("int", "int", schema, "{\"type\":\"integer\"}"));
        }
        rejects(method("int[]", "int", "{\"type\":\"array\",\"items\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"}}}",
                "{\"type\":\"integer\"}"));
        rejects(method("int", "int", "{\"type\":\"integer\"}", "{\"type\":\"integer\",\"additionalProperties\":false}"));
    }

    @Test
    void rejectsMisboundMissingAndDuplicateRequiredParameters() throws Exception {
        var valid = definition();
        for (String input : List.of(
                "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}",
                "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"integer\"}},\"required\":[],\"additionalProperties\":false}",
                "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"integer\"}},\"required\":[\"value\",\"value\"],\"additionalProperties\":false}",
                "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"integer\"}},\"required\":[\"value\"],\"additionalProperties\":true}",
                "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"integer\"}},\"required\":[\"value\"]}")) {
            rejects(new ExerciseDefinition(valid.title(), valid.statement(), valid.entrySpec(), json(input),
                    valid.outputSchema(), valid.constraints(), false, null));
        }
    }

    @Test
    void rejectsInvalidBoundsAndUntrustedLongPatterns() throws Exception {
        for (String bounds : List.of("\"minimum\":1.1", "\"minimum\":\"1\"", "\"minimum\":null",
                "\"minimum\":2147483648", "\"maximum\":-2147483649", "\"minimum\":2,\"maximum\":1")) {
            rejects(method("int", "int", "{\"type\":\"integer\"," + bounds + "}", "{\"type\":\"integer\"}"));
        }
        for (String bounds : List.of("\"minLength\":-1", "\"maxLength\":9007199254740992",
                "\"minLength\":1,\"maxLength\":0", "\"minLength\":1.5", "\"maxLength\":null")) {
            rejects(method("String", "String", "{\"type\":\"string\"," + bounds + "}", "{\"type\":\"string\"}"));
        }
        rejects(method("int[]", "int", "{\"type\":\"array\",\"items\":{\"type\":\"integer\"},\"minItems\":10,\"maxItems\":5}",
                "{\"type\":\"integer\"}"));
        rejects(method("long", "int", "{\"type\":\"string\",\"pattern\":\".*\"}", "{\"type\":\"integer\"}"));
        rejects(method("long", "int", "{\"type\":\"string\"}", "{\"type\":\"integer\"}"));
    }

    @Test
    void rejectsKeywordsUnsupportedTypesAndDuplicatedParameters() throws Exception {
        var valid = definition();
        for (String name : List.of("class", "true", "false", "null", "_", "9value", "a.b", "a\u0000b")) {
            rejects(withEntry(valid, new ExerciseDefinition.EntrySpec("JAVA_METHOD", "Solution", name,
                    valid.entrySpec().parameters(), "int")));
            rejects(withEntry(valid, new ExerciseDefinition.EntrySpec("JAVA_METHOD", "Solution", "solve",
                    List.of(new ExerciseDefinition.Parameter(name, "int")), "int")));
        }
        rejects(withEntry(valid, new ExerciseDefinition.EntrySpec("JAVA_METHOD", "Solution", "solve",
                List.of(new ExerciseDefinition.Parameter("value", "int"), new ExerciseDefinition.Parameter("value", "int")), "int")));
        for (String type : List.of("void", "double", "boolean[]", "int[][]", "Object")) {
            rejects(withEntry(valid, new ExerciseDefinition.EntrySpec("JAVA_METHOD", "Solution", "solve",
                    valid.entrySpec().parameters(), type)));
        }
        rejects(withEntry(valid, new ExerciseDefinition.EntrySpec("EXPLAIN_ONLY", null, null, List.of(), null)));
    }

    @Test
    void enforcesRequiredFieldsAndUnicodeLengthWithoutPromotingConfirmation() throws Exception {
        ObjectNode tree = mapper.valueToTree(definition());
        for (String field : List.of("title", "statement", "entrySpec", "inputSchema", "outputSchema",
                "constraints", "constraintsConfirmed", "constraintSchema")) {
            ObjectNode missing = tree.deepCopy();
            missing.remove(field);
            assertThatThrownBy(() -> mapper.treeToValue(missing, ExerciseDefinition.class))
                    .as("required field %s", field).isInstanceOf(com.fasterxml.jackson.databind.JsonMappingException.class);
        }
        tree.putObject("constraintSchema").put("type", "object");
        rejects(mapper.treeToValue(tree, ExerciseDefinition.class));
        var valid = definition();
        validator.validate(withText(valid, "😀".repeat(100), "文".repeat(20_000)));
        assertThatThrownBy(() -> validator.validate(withText(valid, "😀".repeat(101), "题意")))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("PAYLOAD_TOO_LARGE"));
        assertThatThrownBy(() -> validator.validate(withText(valid, "标题", "😀".repeat(20_001))))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(413));
        rejects(withText(valid, " ", "题意"));
        rejects(new ExerciseDefinition(valid.title(), valid.statement(), valid.entrySpec(), valid.inputSchema(),
                valid.outputSchema(), List.of(""), false, null));
        assertThatCode(() -> validator.validate(valid)).doesNotThrowAnyException();
    }

    private ExerciseDefinition definition() throws Exception {
        return method("int", "int", "{\"type\":\"integer\"}", "{\"type\":\"integer\"}");
    }

    private ExerciseDefinition method(String parameterType, String returnType,
                                       String parameterSchema, String returnSchema) throws Exception {
        return new ExerciseDefinition("计数练习", "返回题目要求的计数",
                new ExerciseDefinition.EntrySpec("JAVA_METHOD", "Solution", "solve",
                        List.of(new ExerciseDefinition.Parameter("value", parameterType)), returnType),
                json("{\"type\":\"object\",\"properties\":{\"value\":" + parameterSchema
                        + "},\"required\":[\"value\"],\"additionalProperties\":false}"),
                json(returnSchema), List.of(), false, null);
    }

    private ExerciseDefinition withEntry(ExerciseDefinition original, ExerciseDefinition.EntrySpec entry) {
        return new ExerciseDefinition(original.title(), original.statement(), entry, original.inputSchema(),
                original.outputSchema(), original.constraints(), original.constraintsConfirmed(), original.constraintSchema());
    }

    private ExerciseDefinition withText(ExerciseDefinition original, String title, String statement) {
        return new ExerciseDefinition(title, statement, original.entrySpec(), original.inputSchema(),
                original.outputSchema(), original.constraints(), original.constraintsConfirmed(), original.constraintSchema());
    }

    private JsonNode json(String source) throws Exception {
        return mapper.readTree(source);
    }

    private void rejects(ExerciseDefinition definition) {
        assertThatThrownBy(() -> validator.validate(definition)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
    }
}
