package cn.edu.smartcoding.backend.exercise;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

/** Separate mutable candidates from the definition in a confirmed ExerciseView. */
public final class ExerciseDtos {
    private ExerciseDtos() {}

    public record CreateRequest(
            @JsonProperty(required = true) String title,
            @JsonProperty(required = true) String rawStatement,
            @JsonProperty(required = true) String language,
            @JsonProperty(required = true) String entryMode) {}

    public record UpdateRequest(
            @JsonProperty(required = true) Long baseDraftRevision,
            @JsonProperty(required = true) String title,
            @JsonProperty(required = true) String rawStatement,
            @JsonProperty(required = true) ExerciseDefinition definition,
            @JsonProperty(required = true) String extractionId) {}

    public record ConfirmRequest(
            @JsonProperty(required = true) Long baseDraftRevision,
            @JsonProperty(required = true) Long baseExerciseVersion,
            @JsonProperty(required = true) Long baseTestVersion,
            @JsonProperty(required = true) Boolean confirmed,
            @JsonProperty(required = true) List<ExerciseTestCases.Write> initialTests) {}

    public record Confirmed(String exerciseId, long exerciseVersion, long testVersion,
                            ExerciseDefinition definition, ExerciseTestCases.TestSet testSet,
                            Capabilities capabilities) {}

    public record UpdateTestsRequest(
            @JsonProperty(required = true) Long exerciseVersion,
            @JsonProperty(required = true) Long baseTestVersion,
            @JsonProperty(required = true) List<ExerciseTestCases.Write> cases) {}

    public record RestoreRequest(
            @JsonProperty(required = true) Long fromExerciseVersion,
            @JsonProperty(required = true) Long fromTestVersion,
            @JsonProperty(required = true) Long baseExerciseVersion,
            @JsonProperty(required = true) Long baseTestVersion,
            @JsonProperty(required = true) Boolean confirmed) {}

    public record Restored(String exerciseId, long exerciseVersion, long testVersion,
                           ExerciseHistoryRepository.Versions restoredFrom, boolean needsNewSubmission) {}

    public record Created(String exerciseId, String status, long draftRevision,
                          Long currentExerciseVersion, Long currentTestVersion, Instant createdAt) {}

    public record Draft(String exerciseId, long draftRevision, String title, String rawStatement,
                        ExerciseDefinition definition, String extractionId, Instant updatedAt) {}

    public record Summary(String exerciseId, String title, String status,
                          Long currentExerciseVersion, Long currentTestVersion,
                          Instant lastPracticedAt, String practiceStatus, Instant updatedAt) {}

    public record View(String exerciseId, String ownerLearnerId, String title, String status,
                       long draftRevision, Long currentExerciseVersion, Long currentTestVersion,
                       ExerciseDefinition definition, ExerciseTestCases.TestSet testSet, Capabilities capabilities,
                       Instant lastPracticedAt, String practiceStatus, Instant updatedAt) {}

    public record Capabilities(boolean compile, boolean run, boolean userTests,
                               boolean trace, boolean prediction, Counterexample counterexample) {
        public static Capabilities confirmed(cn.edu.smartcoding.backend.runner.RunnerClient runner, ExerciseTestCases.TestSet tests) {
            boolean run = runner.available();
            return new Capabilities(run, run, run && tests.cases().stream().anyMatch(ExerciseTestCases.Stored::comparisonEligible),
                    runner.traceAvailable(), false, new Counterexample(false, "ORACLE_UNAVAILABLE"));
        }
        public static Capabilities executionUnavailable() {
            return new Capabilities(false, false, false, false, false,
                    new Counterexample(false, "ORACLE_UNAVAILABLE"));
        }
    }

    public record Counterexample(boolean enabled, String reason) {}
    public record Page<T>(List<T> items, String nextCursor, boolean hasMore) {
        public Page { items = List.copyOf(items); }
    }
}
