package cn.edu.smartcoding.backend.exercise;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** A manually edited candidate definition; saving it does not confirm a problem version. */
public record ExerciseDefinition(
        @JsonProperty(required = true) String title,
        @JsonProperty(required = true) String statement,
        @JsonProperty(required = true) EntrySpec entrySpec,
        @JsonProperty(required = true) JsonNode inputSchema,
        @JsonProperty(required = true) JsonNode outputSchema,
        @JsonProperty(required = true) List<String> constraints,
        @JsonProperty(required = true) Boolean constraintsConfirmed,
        @JsonProperty(required = true) JsonNode constraintSchema) {

    public record EntrySpec(
            @JsonProperty(required = true) String mode,
            @JsonProperty(required = true) String className,
            @JsonProperty(required = true) String methodName,
            @JsonProperty(required = true) List<Parameter> parameters,
            @JsonProperty(required = true) String returnType) {}

    public record Parameter(
            @JsonProperty(required = true) String name,
            @JsonProperty(required = true) String type) {}
}
