package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Tests, confirmation and restore all serialize on the same draft row before checking baselines. */
@Service
public class ExerciseVersionService {
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
    private final ExerciseRepository exercises;
    private final ExerciseConfirmationRepository versions;
    private final ExerciseHistoryRepository history;
    private final ExerciseHistoryCursor cursors;
    private final ExerciseTestCaseValidator tests;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AppProperties properties;
    private final SuggestionSource suggestions;

    public ExerciseVersionService(ExerciseRepository exercises, ExerciseConfirmationRepository versions,
            ExerciseHistoryRepository history, ExerciseHistoryCursor cursors, ExerciseTestCaseValidator tests,
            TransactionTemplate transactions, ObjectMapper mapper, Clock clock, AppProperties properties, SuggestionSource suggestions) {
        this.suggestions = suggestions;
        this.exercises = exercises;
        this.versions = versions;
        this.history = history;
        this.cursors = cursors;
        this.tests = tests;
        this.transactions = transactions;
        this.mapper = mapper;
        this.clock = clock;
        this.properties = properties;
    }

    public ExerciseTestCases.TestSet getTests(String owner, String id, ExerciseQuery.Versions query) {
        var row = owned(owner, id);
        requireConfirmed(row);
        long ev = query.exerciseVersion() == null ? row.exerciseVersion() : query.exerciseVersion();
        long tv = query.testVersion() == null ? row.testVersion() : query.testVersion();
        return snapshot(owner, id, ev, tv).testSet();
    }

    public ExerciseDtos.Page<ExerciseHistoryRepository.Item> history(String owner, String id,
                                                                    ExerciseQuery.HistoryQuery query) {
        owned(owner, id);
        var anchor = cursors.decode(owner, id, query.limit(), query.cursor());
        var rows = history.list(owner, id, query.limit(), anchor);
        boolean hasMore = rows.size() > query.limit();
        var visible = hasMore ? rows.subList(0, query.limit()) : rows;
        String next = null;
        if (hasMore) {
            var last = visible.getLast();
            next = cursors.encode(owner, id, query.limit(),
                    new ExerciseHistoryCursor.Anchor(last.createdAt(), last.historyId()));
        }
        return new ExerciseDtos.Page<>(visible, next, hasMore);
    }

    public ExerciseTestCases.TestSet updateTests(String owner, String id, ExerciseDtos.UpdateTestsRequest request) {
        checkId(id);
        return transactions.execute(tx -> {
            lock(owner, id);
            var row = owned(owner, id);
            positive(request.exerciseVersion(), "exerciseVersion");
            positive(request.baseTestVersion(), "baseTestVersion");
            requireConfirmed(row);
            checkBaseline(row, request.exerciseVersion(), request.baseTestVersion());
            var current = snapshot(owner, id, row.exerciseVersion(), row.testVersion());
            var cases = tests.validate(current.definition(), request.cases(), current.testSet().cases(), "cases",
                    suggestions.allowed(owner,id,current.sourceDraftRevision(),request.cases()));
            long nextTestVersion = next(versions.latest(id).tests());
            Instant now = now();
            var result = new ExerciseTestCases.TestSet(nextTestVersion, row.exerciseVersion(), cases, now);
            versions.insertTests(id, result);
            if (versions.advance(owner, id, row.exerciseVersion(), row.testVersion(), current.definition(), result) != 1) {
                throw conflict();
            }
            history.append(id, "TESTS_UPDATED", result.exerciseVersion(), result.testVersion(), null, now);
            return result;
        });
    }

    public ExerciseDtos.Restored restore(String owner, String id, String key, ExerciseDtos.RestoreRequest request) {
        checkId(id);
        if (key == null || !key.matches("[A-Za-z0-9-]{8,64}")) {
            throw ApiException.invalid("Idempotency-Key", "须为 8—64 位字母、数字或连字符");
        }
        String hash = ConfirmationRequestHash.of(mapper, request);
        return transactions.execute(tx -> {
            lock(owner, id);
            Instant now = now();
            var replay = versions.restoreReplay(owner, id, key, now);
            if (replay.isPresent()) {
                if (!hash.equals(replay.get().requestHash())) {
                    throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "此恢复操作编号已用于不同请求");
                }
                return readRestore(replay.get().responseJson());
            }
            positive(request.fromExerciseVersion(), "fromExerciseVersion");
            positive(request.fromTestVersion(), "fromTestVersion");
            positive(request.baseExerciseVersion(), "baseExerciseVersion");
            positive(request.baseTestVersion(), "baseTestVersion");
            if (!Boolean.TRUE.equals(request.confirmed())) {
                throw ApiException.invalid("confirmed", "必须明确确认恢复并设为 true");
            }
            var row = owned(owner, id);
            requireConfirmed(row);
            checkBaseline(row, request.baseExerciseVersion(), request.baseTestVersion());
            var source = snapshot(owner, id, request.fromExerciseVersion(), request.fromTestVersion());
            if (!Boolean.TRUE.equals(source.definition().constraintsConfirmed())) {
                throw ApiException.invalid("definition.constraintsConfirmed", "历史题意的约束尚未确认");
            }
            // Revalidate the trusted stored snapshot. The old cases supply provenance; a request
            // cannot replace their inputs, expected values or sources during restore.
            var writes = source.testSet().cases().stream().map(item -> new ExerciseTestCases.Write(
                    item.caseId(), item.input(), item.expectedProvided(), item.expected(), item.comparator(),
                    item.expectedProvided(), null)).toList();
            var restoredCases = tests.validate(source.definition(), writes, source.testSet().cases(), "cases");
            var latest = versions.latest(id);
            var testSet = new ExerciseTestCases.TestSet(next(latest.tests()), next(latest.exercise()), restoredCases, now);
            // Keep the original definition's draft lineage, never attribute it to the mutable current draft.
            versions.insert(id, source.sourceDraftRevision(), source.definition(), testSet);
            if (versions.advance(owner, id, request.baseExerciseVersion(), request.baseTestVersion(), source.definition(), testSet) != 1) {
                throw conflict();
            }
            var from = new ExerciseHistoryRepository.Versions(request.fromExerciseVersion(), request.fromTestVersion());
            history.append(id, "RESTORED", testSet.exerciseVersion(), testSet.testVersion(), from, now);
            var response = new ExerciseDtos.Restored(id, testSet.exerciseVersion(), testSet.testVersion(), from, true);
            versions.saveRestoreReplay(owner, id, key, hash, response, now.plus(properties.security().idempotencyTtl()));
            return response;
        });
    }

    private ExerciseRepository.Row owned(String owner, String id) {
        checkId(id);
        return exercises.findOwned(owner, id).orElseThrow(ExerciseVersionService::missing);
    }

    private void lock(String owner, String id) {
        if (!versions.lockOwnedDraft(owner, id)) throw missing();
    }

    private ExerciseConfirmationRepository.Snapshot snapshot(String owner, String id, long ev, long tv) {
        return versions.snapshot(owner, id, ev, tv)
                .orElseThrow(() -> new ApiException(409, "TEST_VERSION_MISMATCH", "指定题意与测试版本组合不存在"));
    }

    private static void requireConfirmed(ExerciseRepository.Row row) {
        if (!row.status().equals("CONFIRMED")) {
            throw new ApiException(409, "EXERCISE_NOT_CONFIRMED", "请先确认题意，再维护测试或恢复历史");
        }
    }

    private static void checkBaseline(ExerciseRepository.Row row, Long ev, Long tv) {
        if (!Objects.equals(row.exerciseVersion(), ev) || !Objects.equals(row.testVersion(), tv)) throw conflict();
    }

    private static void checkId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) throw ApiException.invalid("exerciseId", "练习编号格式不合法");
    }

    private static void positive(Long value, String field) {
        if (value == null || value < 1 || value > MAX_SAFE_INTEGER) throw ApiException.invalid(field, "须为正的安全整数");
    }

    private static long next(long version) {
        if (version >= MAX_SAFE_INTEGER) throw new ApiException(409, "VERSION_CONFLICT", "版本号已达到上限");
        return version + 1;
    }

    private static ApiException missing() { return new ApiException(404, "RESOURCE_NOT_FOUND", "资源不存在或无权访问"); }
    private static ApiException conflict() { return new ApiException(409, "VERSION_CONFLICT", "当前题意或测试版本已变化，请重新读取后操作"); }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private ExerciseDtos.Restored readRestore(String json) {
        try { return mapper.readValue(json, ExerciseDtos.Restored.class); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot read restore response", error); }
    }
}
