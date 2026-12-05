package cn.edu.smartcoding.backend.exercise;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;

/** User writes never contain server-assigned provenance or verification fields. */
public final class ExerciseTestCases {
    private ExerciseTestCases() {}

    public record Comparator(
            @JsonProperty(required = true) String type,
            @JsonProperty(required = true) Boolean ignoreOneFinalNewline) {}

    public record Write(
            String caseId,
            @JsonProperty(required = true) JsonNode input,
            @JsonProperty(required = true) Boolean expectedProvided,
            @JsonProperty(required = true) JsonNode expected,
            @JsonProperty(required = true) Comparator comparator,
            @JsonProperty(required = true) Boolean userConfirmed,
            String suggestionId) {}

    public record Stored(String caseId, JsonNode input, boolean expectedProvided, JsonNode expected,
                         String expectedSource, String verificationStatus, Comparator comparator,
                         boolean comparisonEligible, String suggestionId) {}

    public record TestSet(long testVersion, long exerciseVersion, List<Stored> cases, Instant createdAt) {
        public TestSet { cases = List.copyOf(cases); }
    }
}
