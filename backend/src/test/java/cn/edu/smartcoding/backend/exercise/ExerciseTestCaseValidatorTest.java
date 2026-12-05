package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.config.AppProperties;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExerciseTestCaseValidatorTest {
    private static final ExerciseTestCases.Comparator JSON = new ExerciseTestCases.Comparator("EXACT_JSON", false);
    private static final ExerciseTestCases.Comparator TEXT = new ExerciseTestCases.Comparator("EXACT_TEXT", true);
    private static final String INTEGER = "{\"type\":\"integer\"}";
    private static final String STRING = "{\"type\":\"string\"}";
    private static final String LONG = "{\"type\":\"string\",\"pattern\":\"^-?(0|[1-9][0-9]*)$\"}";
    private final ObjectMapper mapper = new ObjectMapper();
    private final ExerciseTestCaseValidator validator = validator(16_384, 65_536, 30);

    @Test
    void createsServerIdsAndMarksConfirmedAnswersWithoutPromotingTheirCorrectness() throws Exception {
        var write = write("{\"value\":2}", "999");
        var cases = validator.validate(method("int", INTEGER), List.of(write, write), List.of());
        assertThat(cases).hasSize(2);
        assertThat(cases.getFirst().caseId()).startsWith("uc-").isNotEqualTo(cases.getLast().caseId());
        assertThat(cases.getFirst().expected()).isEqualTo(json("999"));
        assertThat(cases.getFirst().expectedSource()).isEqualTo("USER");
        assertThat(cases.getFirst().verificationStatus()).isEqualTo("USER_CONFIRMED");
        assertThat(cases.getFirst().comparisonEligible()).isTrue();
        assertThat(cases.getFirst().suggestionId()).isNull();
    }

    @Test
    void supportsEmptyTestSetsAndUnconfirmedObservationCases() throws Exception {
        var definition = method("int", INTEGER);
        assertThat(validator.validate(definition, List.of(), List.of())).isEmpty();
        for (boolean userConfirmed : List.of(false, true)) {
            var observation = new ExerciseTestCases.Write(null, json("{\"value\":1}"), false,
                    NullNode.getInstance(), JSON, userConfirmed, null);
            var stored = validator.validate(definition, List.of(observation), List.of()).getFirst();
            assertThat(stored.expectedProvided()).isFalse();
            assertThat(stored.expected().isNull()).isTrue();
            assertThat(stored.expectedSource()).isNull();
            assertThat(stored.verificationStatus()).isEqualTo("UNVERIFIED");
            assertThat(stored.comparisonEligible()).isFalse();
        }
    }

    @Test
    void rejectsContradictoryOrUnconfirmedExpectationsAndNullFlags() throws Exception {
        var input = json("{\"value\":1}");
        var definition = method("int", INTEGER);
        for (var invalid : List.of(
                new ExerciseTestCases.Write(null, input, true, NullNode.getInstance(), JSON, true, null),
                new ExerciseTestCases.Write(null, input, true, json("1"), JSON, false, null),
                new ExerciseTestCases.Write(null, input, false, json("1"), JSON, false, null),
                new ExerciseTestCases.Write(null, input, null, json("1"), JSON, true, null),
                new ExerciseTestCases.Write(null, input, true, json("1"), JSON, null, null))) {
            rejects(validator, definition, invalid, 400, "VALIDATION_ERROR");
        }
    }

    @Test
    void validatesIntBoundsAndNeverCoercesJsonTypes() throws Exception {
        var unconstrained = method("int", INTEGER);
        for (String valid : List.of("-2147483648", "2147483647")) {
            validator.validate(unconstrained, List.of(write("{\"value\":" + valid + "}", valid)), List.of());
        }
        for (String invalid : List.of("2147483648", "-2147483649", "1.0", "\"1\"", "true", "null", "[]", "{}")) {
            rejects(validator, unconstrained, write("{\"value\":" + invalid + "}", "1"), 400, "INPUT_INVALID");
            rejects(validator, unconstrained, write("{\"value\":1}", invalid), 400,
                    "null".equals(invalid) ? "VALIDATION_ERROR" : "INPUT_INVALID");
        }
        var bounded = method("int", "{\"type\":\"integer\",\"minimum\":-2,\"maximum\":2}");
        validator.validate(bounded, List.of(write("{\"value\":-2}", "2")), List.of());
        rejects(validator, bounded, write("{\"value\":-3}", "2"), 400, "INPUT_INVALID");
        rejects(validator, bounded, write("{\"value\":2}", "3"), 400, "INPUT_INVALID");
    }

    @Test
    void keepsLongsAsDecimalStringsAndChecksTheirFullRange() throws Exception {
        var definition = method("long", LONG);
        for (String valid : List.of("-9223372036854775808", "9223372036854775807", "0", "-0")) {
            validator.validate(definition, List.of(write("{\"value\":\"" + valid + "\"}", "\"" + valid + "\"")), List.of());
        }
        for (String invalid : List.of("\"9223372036854775808\"", "\"-9223372036854775809\"", "1", "\"01\"",
                "\"+1\"", "\"1.0\"", "\"1e3\"", "\" 1\"", "\"1\\n\"")) {
            rejects(validator, definition, write("{\"value\":" + invalid + "}", "\"0\""), 400, "INPUT_INVALID");
            rejects(validator, definition, write("{\"value\":\"0\"}", invalid), 400, "INPUT_INVALID");
        }
    }

    @Test
    void countsUnicodeCodepointsAndPreservesTextVerbatim() throws Exception {
        var bounded = method("String", "{\"type\":\"string\",\"minLength\":1,\"maxLength\":2}");
        validator.validate(bounded, List.of(write("{\"value\":\"😀😀\"}", "\"😀\"")), List.of());
        rejects(validator, bounded, write("{\"value\":\"😀😀😀\"}", "\"a\""), 400, "INPUT_INVALID");
        rejects(validator, bounded, write("{\"value\":\"a\"}", "\"\""), 400, "INPUT_INVALID");
        var input = mapper.createObjectNode().put("stdin", "1 2\r\n");
        var expected = mapper.getNodeFactory().textNode("3\r\n\n");
        var write = new ExerciseTestCases.Write(null, input, true, expected, TEXT, true, null);
        var stored = validator.validate(main(), List.of(write), List.of()).getFirst();
        assertThat(stored.input().get("stdin").textValue()).isEqualTo("1 2\r\n");
        assertThat(stored.expected().textValue()).isEqualTo("3\r\n\n");
    }

    @Test
    void checksOneDimensionalArrayBoundsAndElementTypes() throws Exception {
        var ints = method("int[]", "{\"type\":\"array\",\"items\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":2},\"minItems\":1,\"maxItems\":2}");
        validator.validate(ints, List.of(write("{\"value\":[0,2]}", "[1]")), List.of());
        for (String invalid : List.of("[]", "[1,1,1]", "[3]", "[[1]]", "[null]", "[\"1\"]")) {
            rejects(validator, ints, write("{\"value\":" + invalid + "}", "[1]"), 400, "INPUT_INVALID");
            rejects(validator, ints, write("{\"value\":[1]}", invalid), 400, "INPUT_INVALID");
        }
        var longs = method("long[]", "{\"type\":\"array\",\"items\":" + LONG + "}");
        validator.validate(longs, List.of(write("{\"value\":[\"9223372036854775807\"]}", "[\"-1\"]")), List.of());
        rejects(validator, longs, write("{\"value\":[1]}", "[]"), 400, "INPUT_INVALID");
        var strings = method("String[]", "{\"type\":\"array\",\"items\":{\"type\":\"string\",\"maxLength\":1}}");
        validator.validate(strings, List.of(write("{\"value\":[\"😀\"]}", "[\"a\"]")), List.of());
        rejects(validator, strings, write("{\"value\":[\"ab\"]}", "[]"), 400, "INPUT_INVALID");
    }

    @Test
    void requiresExactlyTheDeclaredInputFieldsIncludingMainStdin() throws Exception {
        var definition = method("boolean", "{\"type\":\"boolean\"}");
        validator.validate(definition, List.of(write("{\"value\":true}", "false")), List.of());
        for (String invalid : List.of("{}", "{\"value\":true,\"other\":1}", "{\"value\":\"true\"}", "null", "[]", "true")) {
            rejects(validator, definition, write(invalid, "false"), 400, "INPUT_INVALID");
        }
        var invalidMain = new ExerciseTestCases.Write(null, json("{\"args\":[]}"), true, json("\"\""), TEXT, true, null);
        rejects(validator, main(), invalidMain, 400, "INPUT_INVALID");
        var zeroParameters = new ExerciseDefinition("常量", "返回固定整数", new ExerciseDefinition.EntrySpec(
                "JAVA_METHOD", "Solution", "solve", List.of(), "int"), json("{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}"),
                json(INTEGER), List.of(), true, null);
        validator.validate(zeroParameters, List.of(write("{}", "1")), List.of());
    }

    @Test
    void requiresAnExplicitComparatorMatchingTheEntryMode() throws Exception {
        for (var comparator : List.of(TEXT, new ExerciseTestCases.Comparator("EXACT_JSON", true),
                new ExerciseTestCases.Comparator("EXACT_JSON", null), new ExerciseTestCases.Comparator(null, false))) {
            var invalid = new ExerciseTestCases.Write(null, json("{\"value\":1}"), true, json("1"), comparator, true, null);
            rejects(validator, method("int", INTEGER), invalid, 400, "VALIDATION_ERROR");
        }
        rejects(validator, method("int", INTEGER), new ExerciseTestCases.Write(null, json("{\"value\":1}"),
                false, NullNode.getInstance(), null, false, null), 400, "VALIDATION_ERROR");
        rejects(validator, main(), new ExerciseTestCases.Write(null, json("{\"stdin\":\"\"}"),
                true, json("\"\""), JSON, true, null), 400, "VALIDATION_ERROR");
        validator.validate(main(), List.of(new ExerciseTestCases.Write(null, json("{\"stdin\":\"\"}"),
                true, json("\"\""), new ExerciseTestCases.Comparator("EXACT_TEXT", false), true, null)), List.of());
    }

    @Test
    void rejectsUnknownCaseIdsAndDuplicatesButRetainsAValidPreviousId() throws Exception {
        var definition = method("int", INTEGER);
        var previous = validator.validate(definition, List.of(write("{\"value\":1}", "1")), List.of());
        var update = new ExerciseTestCases.Write(previous.getFirst().caseId(), json("{\"value\":2}"), true,
                json("2"), JSON, true, null);
        rejects(validator, definition, update, 400, "VALIDATION_ERROR");
        assertThat(validator.validate(definition, List.of(update), previous).getFirst().caseId()).isEqualTo(update.caseId());
        assertThatThrownBy(() -> validator.validate(definition, List.of(update, update), previous))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
    }

    @Test
    void preservesInheritedModelProvenanceOnlyWhileTheEvidenceIsUnchanged() throws Exception {
        var definition = method("int", INTEGER);
        var old = new ExerciseTestCases.Stored("uc-saved", json("{\"value\":1}"), true, json("2"),
                "MODEL_SUGGESTED", "USER_CONFIRMED", JSON, true, "suggestion-saved");
        var same = new ExerciseTestCases.Write(old.caseId(), old.input(), true, old.expected(), JSON, true, null);
        var inherited = validator.validate(definition, List.of(same), List.of(old)).getFirst();
        assertThat(inherited.expectedSource()).isEqualTo("MODEL_SUGGESTED");
        assertThat(inherited.suggestionId()).isEqualTo("suggestion-saved");
        assertThat(inherited.verificationStatus()).isEqualTo("USER_CONFIRMED");
        for (var changed : List.of(
                new ExerciseTestCases.Write(old.caseId(), json("{\"value\":2}"), true, old.expected(), JSON, true, null),
                new ExerciseTestCases.Write(old.caseId(), old.input(), true, json("3"), JSON, true, null))) {
            var stored = validator.validate(definition, List.of(changed), List.of(old)).getFirst();
            assertThat(stored.expectedSource()).isEqualTo("USER");
            assertThat(stored.suggestionId()).isNull();
        }
        var observation = new ExerciseTestCases.Write(old.caseId(), old.input(), false, NullNode.getInstance(), JSON, false, null);
        var stored = validator.validate(definition, List.of(observation), List.of(old)).getFirst();
        assertThat(stored.expectedSource()).isNull();
        assertThat(stored.suggestionId()).isNull();
        assertThat(stored.comparisonEligible()).isFalse();
    }

    @Test
    void forbidsUnimplementedModelSuggestionReferencesAndPrivilegedWriteFields() throws Exception {
        for (String suggestionId : List.of("suggestion-1", "", "invalid/suggestion")) {
            var suggested = new ExerciseTestCases.Write(null, json("{\"value\":1}"), true, json("1"), JSON, true, suggestionId);
            rejects(validator, method("int", INTEGER), suggested, 403, "FEATURE_DISABLED");
        }
        ObjectNode tree = mapper.valueToTree(write("{\"value\":1}", "1"));
        for (String field : List.of("expectedSource", "verificationStatus", "comparisonEligible", "oracleStatus")) {
            ObjectNode forged = tree.deepCopy();
            forged.put(field, "REVIEWED");
            assertThatThrownBy(() -> mapper.treeToValue(forged, ExerciseTestCases.Write.class))
                    .isInstanceOf(JsonMappingException.class);
        }
    }

    @Test
    void distinguishesRequiredNullExpectedFromOmittedFields() throws Exception {
        ObjectNode tree = mapper.valueToTree(new ExerciseTestCases.Write(null, json("{\"value\":1}"), false,
                NullNode.getInstance(), JSON, false, null));
        assertThat(mapper.treeToValue(tree, ExerciseTestCases.Write.class).expected().isNull()).isTrue();
        for (String field : List.of("input", "expectedProvided", "expected", "comparator", "userConfirmed")) {
            ObjectNode missing = tree.deepCopy();
            missing.remove(field);
            assertThatThrownBy(() -> mapper.treeToValue(missing, ExerciseTestCases.Write.class))
                    .as("required field %s", field).isInstanceOf(JsonMappingException.class);
        }
        for (String field : List.of("type", "ignoreOneFinalNewline")) {
            ObjectNode missing = tree.deepCopy();
            ((ObjectNode) missing.get("comparator")).remove(field);
            assertThatThrownBy(() -> mapper.treeToValue(missing, ExerciseTestCases.Write.class))
                    .isInstanceOf(JsonMappingException.class);
        }
    }

    @Test
    void enforcesConfiguredCaseAndUtf8ByteLimitsInclusively() throws Exception {
        var definition = method("String", STRING);
        var sample = write("{\"value\":\"😀\"}", "\"😀\"");
        int inputBytes = mapper.writeValueAsBytes(sample.input()).length;
        int outputBytes = "😀".getBytes(StandardCharsets.UTF_8).length;
        validator(inputBytes, outputBytes, 30).validate(definition, List.of(sample), List.of());
        rejects(validator(inputBytes - 1, outputBytes, 30), definition, sample, 413, "PAYLOAD_TOO_LARGE");
        rejects(validator(inputBytes, outputBytes - 1, 30), definition, sample, 413, "PAYLOAD_TOO_LARGE");
        var integer = method("int", INTEGER);
        var write = write("{\"value\":1}", "1");
        assertThat(validator.validate(integer, Collections.nCopies(30, write), List.of())).hasSize(30);
        assertThatThrownBy(() -> validator.validate(integer, Collections.nCopies(31, write), List.of()))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(413);
                    assertThat(error.code()).isEqualTo("PAYLOAD_TOO_LARGE");
                });
    }

    @Test
    void copiesEvidenceWithoutMutatingTheRequestOrItsDefinition() throws Exception {
        var definition = method("int[]", "{\"type\":\"array\",\"items\":{\"type\":\"integer\"}}");
        JsonNode definitionBefore = mapper.valueToTree(definition);
        var write = write("{\"value\":[1]}", "[2]");
        JsonNode writeBefore = mapper.valueToTree(write);
        var stored = validator.validate(definition, List.of(write), List.of()).getFirst();
        assertThat(mapper.<JsonNode>valueToTree(definition)).isEqualTo(definitionBefore);
        assertThat(mapper.<JsonNode>valueToTree(write)).isEqualTo(writeBefore);
        ((com.fasterxml.jackson.databind.node.ArrayNode) write.input().get("value")).add(3);
        ((com.fasterxml.jackson.databind.node.ArrayNode) write.expected()).add(4);
        assertThat(stored.input()).isEqualTo(json("{\"value\":[1]}"));
        assertThat(stored.expected()).isEqualTo(json("[2]"));
    }

    private ExerciseTestCaseValidator validator(int inputBytes, int outputBytes, int userCases) {
        return new ExerciseTestCaseValidator(new AppProperties(null, new AppProperties.Limits(
                65_536, inputBytes, 2, 10_000, 3_000, 30_000, 800, outputBytes, 120_000,
                userCases, 20_000, 1, 1, 1, 262_144), null), mapper);
    }

    private ExerciseDefinition method(String type, String schema) throws Exception {
        return new ExerciseDefinition("测试练习", "按照题意完成方法", new ExerciseDefinition.EntrySpec(
                "JAVA_METHOD", "Solution", "solve", List.of(new ExerciseDefinition.Parameter("value", type)), type),
                json("{\"type\":\"object\",\"properties\":{\"value\":" + schema
                        + "},\"required\":[\"value\"],\"additionalProperties\":false}"),
                json(schema), List.of(), true, null);
    }

    private ExerciseDefinition main() throws Exception {
        return new ExerciseDefinition("输入输出", "原样输出文本", new ExerciseDefinition.EntrySpec(
                "JAVA_MAIN", "Main", "main", List.of(new ExerciseDefinition.Parameter("args", "String[]")), "void"),
                json("{\"type\":\"object\",\"properties\":{\"stdin\":{\"type\":\"string\"}},\"required\":[\"stdin\"],\"additionalProperties\":false}"),
                json(STRING), List.of(), true, null);
    }

    private ExerciseTestCases.Write write(String input, String expected) throws Exception {
        return new ExerciseTestCases.Write(null, json(input), true, json(expected), JSON, true, null);
    }

    private JsonNode json(String text) throws Exception { return mapper.readTree(text); }

    private void rejects(ExerciseTestCaseValidator validator, ExerciseDefinition definition,
                         ExerciseTestCases.Write write, int status, String code) {
        assertThatThrownBy(() -> validator.validate(definition, List.of(write), List.of()))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(status);
                    assertThat(error.code()).isEqualTo(code);
                });
    }
}
