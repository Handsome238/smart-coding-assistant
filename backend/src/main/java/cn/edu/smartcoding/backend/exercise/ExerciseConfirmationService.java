package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ExerciseConfirmationService {
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
    private final ExerciseRepository exercises;
    private final ExerciseConfirmationRepository confirmations;
    private final ExerciseDefinitionValidator definitions;
    private final ExerciseTestCaseValidator tests;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AppProperties properties;
    private final ExerciseHistoryRepository history;
    private final SuggestionSource suggestions;
    private final cn.edu.smartcoding.backend.runner.RunnerClient runner;

    public ExerciseConfirmationService(ExerciseRepository exercises, ExerciseConfirmationRepository confirmations,
            ExerciseDefinitionValidator definitions, ExerciseTestCaseValidator tests, TransactionTemplate transactions,
            ObjectMapper mapper, Clock clock, AppProperties properties, ExerciseHistoryRepository history,
            cn.edu.smartcoding.backend.runner.RunnerClient runner, SuggestionSource suggestions) {
        this.suggestions = suggestions;
        this.runner = runner;
        this.exercises = exercises;
        this.confirmations = confirmations;
        this.definitions = definitions;
        this.tests = tests;
        this.transactions = transactions;
        this.mapper = mapper;
        this.clock = clock;
        this.properties = properties;
        this.history = history;
    }

    public ExerciseDtos.Confirmed confirm(String owner, String id, String key, ExerciseDtos.ConfirmRequest request) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) {
            throw ApiException.invalid("exerciseId", "练习编号格式不合法");
        }
        if (key == null || !key.matches("[A-Za-z0-9-]{8,64}")) {
            throw ApiException.invalid("Idempotency-Key", "须为 8—64 位字母、数字或连字符");
        }
        String requestHash = ConfirmationRequestHash.of(mapper, request);
        return transactions.execute(tx -> {
            if (!confirmations.lockOwnedDraft(owner, id)) {
                throw new ApiException(404, "RESOURCE_NOT_FOUND", "资源不存在或无权访问");
            }
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            // Lookup occurs after the DB row lock. A concurrent retry observes the committed
            // original response before checking baselines that the first confirmation changed.
            var replay = confirmations.replay(owner, id, key, now);
            if (replay.isPresent()) {
                if (!requestHash.equals(replay.get().requestHash())) {
                    throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "此确认操作编号已用于不同请求");
                }
                return read(replay.get().responseJson(), ExerciseDtos.Confirmed.class);
            }
            var draft = exercises.findOwned(owner, id).orElseThrow(
                    () -> new ApiException(404, "RESOURCE_NOT_FOUND", "资源不存在或无权访问"));
            validateRequest(request);
            if (draft.revision() != request.baseDraftRevision()
                    || !Objects.equals(draft.exerciseVersion(), request.baseExerciseVersion())
                    || !Objects.equals(draft.testVersion(), request.baseTestVersion())) {
                throw conflict();
            }
            if (draft.definitionJson() == null) {
                throw new ApiException(409, "EXERCISE_NOT_CONFIRMED", "请先保存完整的候选题意定义");
            }
            var definition = read(draft.definitionJson(), ExerciseDefinition.class);
            definitions.validate(definition);
            if (!Boolean.TRUE.equals(definition.constraintsConfirmed())) {
                throw ApiException.invalid("definition.constraintsConfirmed", "请先明确确认输入输出、约束和入口");
            }

            List<ExerciseTestCases.Stored> previous = List.of();
            if (draft.exerciseVersion() != null) {
                previous = confirmations.snapshot(owner, id, draft.exerciseVersion(), draft.testVersion())
                        .orElseThrow(() -> new IllegalStateException("Missing current test snapshot"))
                        .testSet().cases();
            }
            // Validate the entire suite before writing any immutable rows.
            var cases = tests.validate(definition, request.initialTests(), previous,"initialTests",
                    suggestions.allowed(owner,id,draft.revision(),request.initialTests()));
            var latest = confirmations.latest(id);
            if (latest.exercise() >= MAX_SAFE_INTEGER || latest.tests() >= MAX_SAFE_INTEGER) {
                throw new ApiException(409, "VERSION_CONFLICT", "版本号已达到上限");
            }
            var testSet = new ExerciseTestCases.TestSet(latest.tests() + 1, latest.exercise() + 1, cases, now);
            confirmations.insert(id, draft.revision(), definition, testSet);
            if (confirmations.advance(owner, id, request.baseExerciseVersion(), request.baseTestVersion(), definition, testSet) != 1) throw conflict();
            history.append(id, draft.exerciseVersion() == null ? "CONFIRMED" : "DEFINITION_UPDATED",
                    testSet.exerciseVersion(), testSet.testVersion(), null, now);
            var response = new ExerciseDtos.Confirmed(id, testSet.exerciseVersion(), testSet.testVersion(),
                    definition, testSet, ExerciseDtos.Capabilities.confirmed(runner,testSet));
            confirmations.saveReplay(owner, id, key, requestHash, response, now.plus(properties.security().idempotencyTtl()));
            return response;
        });
    }

    private static void validateRequest(ExerciseDtos.ConfirmRequest request) {
        positive(request.baseDraftRevision(), "baseDraftRevision", false);
        positive(request.baseExerciseVersion(), "baseExerciseVersion", true);
        positive(request.baseTestVersion(), "baseTestVersion", true);
        if ((request.baseExerciseVersion() == null) != (request.baseTestVersion() == null)) {
            throw ApiException.invalid("baseExerciseVersion", "题意和测试基线须同时为 null 或同时为正版本");
        }
        if (!Boolean.TRUE.equals(request.confirmed())) {
            throw ApiException.invalid("confirmed", "必须由用户明确确认并设为 true");
        }
        if (request.initialTests() == null) {
            throw ApiException.invalid("initialTests", "必须提供测试数组，无测试时使用空数组");
        }
    }

    private static void positive(Long value, String field, boolean nullable) {
        if (value == null && nullable) return;
        if (value == null || value < 1 || value > MAX_SAFE_INTEGER) {
            throw ApiException.invalid(field, "须为正的安全整数");
        }
    }

    private static ApiException conflict() {
        return new ApiException(409, "VERSION_CONFLICT", "草稿或当前版本已变化，请重新读取后确认");
    }

    private <T> T read(String json, Class<T> type) {
        try { return mapper.readValue(json, type); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot read confirmation snapshot", error); }
    }
}
