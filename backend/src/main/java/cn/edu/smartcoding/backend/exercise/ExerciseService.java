package cn.edu.smartcoding.backend.exercise;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ExerciseService {
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
    private final ExerciseRepository repository;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AppProperties properties;
    private final ExerciseDefinitionValidator definitions;
    private final ExerciseCursor cursors;
    private final ExerciseConfirmationRepository confirmations;
    private final cn.edu.smartcoding.backend.runner.RunnerClient runner;
    private final SuggestionSource suggestions;

    public ExerciseService(ExerciseRepository repository, TransactionTemplate transactions,
                           ObjectMapper mapper, Clock clock, AppProperties properties,
                           ExerciseDefinitionValidator definitions, ExerciseCursor cursors,
                           ExerciseConfirmationRepository confirmations, cn.edu.smartcoding.backend.runner.RunnerClient runner,
                           SuggestionSource suggestions) {
        this.suggestions = suggestions;
        this.runner = runner;
        this.repository = repository; this.transactions = transactions; this.mapper = mapper;
        this.clock = clock; this.properties = properties; this.definitions = definitions; this.cursors = cursors;
        this.confirmations = confirmations;
    }

    /** Single-instance acceptance: the monitor spans the commit, as in session creation. */
    public synchronized ExerciseDtos.Created create(String owner, String key, ExerciseDtos.CreateRequest request) {
        if (key == null || !key.matches("[A-Za-z0-9-]{8,64}")) {
            throw ApiException.invalid("Idempotency-Key", "须为 8—64 位字母、数字或连字符");
        }
        checkText(request.title(), "title", 100);
        checkText(request.rawStatement(), "rawStatement", properties.limits().statementChars());
        if (request.language() == null || !Set.of("java", "c").contains(request.language())) {
            throw ApiException.invalid("language", "只能为 java 或 c");
        }
        if (request.entryMode() == null || !Set.of("JAVA_METHOD", "JAVA_MAIN").contains(request.entryMode())) {
            throw ApiException.invalid("entryMode", "只能为 JAVA_METHOD 或 JAVA_MAIN");
        }
        if (request.language().equals("c")) throw new ApiException(403, "FEATURE_DISABLED", "C 语言练习尚未开放");
        String hash = sha256(json(request));
        return transactions.execute(tx -> {
            Instant now = now();
            var replay = repository.replay(owner, key, now);
            if (replay.isPresent()) {
                if (!replay.get().requestHash().equals(hash)) {
                    throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "此操作编号已用于不同请求");
                }
                return decode(replay.get().responseJson(), ExerciseDtos.Created.class);
            }
            var created = new ExerciseDtos.Created("ex-" + UUID.randomUUID(), "DRAFT", 1, null, null, now);
            repository.insert(owner, request, created);
            repository.saveReplay(owner, key, hash, json(created), now.plus(properties.security().idempotencyTtl()));
            return created;
        });
    }

    public ExerciseDtos.Page<ExerciseDtos.Summary> list(String owner, ExerciseQuery.ListQuery query) {
        var rows = repository.list(owner, query, cursors.decode(owner, query));
        boolean hasMore = rows.size() > query.limit();
        var visible = hasMore ? rows.subList(0, query.limit()) : rows;
        String next = hasMore ? cursors.encode(owner, query, visible.getLast().anchor()) : null;
        return new ExerciseDtos.Page<>(visible.stream().map(ExerciseRepository.Row::summary).toList(), next, hasMore);
    }

    public ExerciseConfirmationRepository.Snapshot getConfirmed(String owner, String id, long ev, long tv) {
        if ("DRAFT".equals(owned(owner,id).status())) {
            throw new ApiException(409, "EXERCISE_NOT_CONFIRMED", "请先确认题意");
        }
        return confirmations.snapshot(owner,id,ev,tv)
                .orElseThrow(() -> new ApiException(409, "TEST_VERSION_MISMATCH", "题意与测试版本不匹配"));
    }

    public ExerciseDtos.View get(String owner, String id, ExerciseQuery.Versions versions) {
        var row = owned(owner, id);
        if (row.status().equals("DRAFT")) {
            if (versions.exerciseVersion() != null) {
                throw ApiException.invalid("exerciseVersion", "未确认草稿没有题意与测试版本，请省略版本参数");
            }
            return new ExerciseDtos.View(row.exerciseId(), row.owner(), row.title(), row.status(), row.revision(),
                    null, null, null, null, ExerciseDtos.Capabilities.executionUnavailable(),
                    row.lastPracticedAt(), row.practiceStatus(), row.updatedAt());
        }
        long exerciseVersion = versions.exerciseVersion() == null ? row.exerciseVersion() : versions.exerciseVersion();
        long testVersion = versions.testVersion() == null ? row.testVersion() : versions.testVersion();
        var snapshot = confirmations.snapshot(owner, id, exerciseVersion, testVersion)
                .orElseThrow(() -> new ApiException(409, "TEST_VERSION_MISMATCH", "指定题意与测试版本组合不存在"));
        return new ExerciseDtos.View(row.exerciseId(), row.owner(), snapshot.definition().title(), row.status(), row.revision(),
                row.exerciseVersion(), row.testVersion(), snapshot.definition(), snapshot.testSet(), ExerciseDtos.Capabilities.confirmed(runner,snapshot.testSet()),
                row.lastPracticedAt(), row.practiceStatus(), row.updatedAt());
    }

    public record ExtractionDraft(ExerciseDtos.Draft draft, String entryMode) {}
    public ExtractionDraft forExtraction(String owner, String id) {
        var row=owned(owner,id);
        var draft=toDraft(row);
        String mode=draft.definition()==null ? row.entryMode() : draft.definition().entrySpec().mode();
        return new ExtractionDraft(draft,mode);
    }

    public ExerciseDtos.Draft draft(String owner, String id) { return toDraft(owned(owner, id)); }

    public ExerciseDtos.Draft update(String owner, String id, ExerciseDtos.UpdateRequest request) {
        return transactions.execute(tx -> {
            var row = owned(owner, id);
            if (request.baseDraftRevision() == null || request.baseDraftRevision() < 1
                    || request.baseDraftRevision() >= MAX_SAFE_INTEGER) {
                throw ApiException.invalid("baseDraftRevision", "须为可递增的正安全整数");
            }
            if (row.revision() != request.baseDraftRevision()) throw conflict();
            checkText(request.title(), "title", 100);
            checkText(request.rawStatement(), "rawStatement", properties.limits().statementChars());
            if (request.extractionId() != null) {
                suggestions.apply(owner,id,row.revision(),request.extractionId());
                if (request.definition()==null || !request.rawStatement().equals(row.rawStatement()))
                    throw new ApiException(409,"EXTRACTION_STALE","应用提取结果时须保留原题面并提供候选定义");
            }
            definitions.validate(request.definition());
            Instant now = now();
            String definitionJson = request.definition() == null ? null : json(request.definition());
            // A separate confirmation click must not orphan a suggestion from the preceding save.
            var saved = request;
            boolean retainSuggestions=onlyConfirmsConstraints(row,request);
            if (retainSuggestions) {
                saved = new ExerciseDtos.UpdateRequest(row.revision(),request.title(),request.rawStatement(),
                        request.definition(),row.extractionId());
            }
            if (repository.updateDraft(owner, id, saved, definitionJson, now) != 1) throw conflict();
            if (retainSuggestions) suggestions.confirm(owner,id,row.revision(),row.extractionId());
            repository.touchResource(owner, id, request.title(), now);
            return new ExerciseDtos.Draft(id, request.baseDraftRevision() + 1, request.title(), request.rawStatement(),
                    request.definition(), saved.extractionId(), now);
        });
    }

    private boolean onlyConfirmsConstraints(ExerciseRepository.Row row, ExerciseDtos.UpdateRequest update) {
        if (row.extractionId()==null || update.extractionId()!=null || row.definitionJson()==null
                || update.definition()==null || !Boolean.TRUE.equals(update.definition().constraintsConfirmed())
                || !row.draftTitle().equals(update.title()) || !row.rawStatement().equals(update.rawStatement())) return false;
        var previous=decode(row.definitionJson(),ExerciseDefinition.class);
        if (!Boolean.FALSE.equals(previous.constraintsConfirmed())) return false;
        var expected=new ExerciseDefinition(previous.title(),previous.statement(),previous.entrySpec(),previous.inputSchema(),
                previous.outputSchema(),previous.constraints(),true,previous.constraintSchema());
        return expected.equals(update.definition());
    }

    private ExerciseRepository.Row owned(String owner, String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) {
            throw ApiException.invalid("exerciseId", "练习编号格式不合法");
        }
        return repository.findOwned(owner, id)
                .orElseThrow(() -> new ApiException(404, "RESOURCE_NOT_FOUND", "资源不存在或无权访问"));
    }
    private ExerciseDtos.Draft toDraft(ExerciseRepository.Row row) {
        ExerciseDefinition definition = row.definitionJson() == null ? null
                : decode(row.definitionJson(), ExerciseDefinition.class);
        return new ExerciseDtos.Draft(row.exerciseId(), row.revision(), row.draftTitle(), row.rawStatement(),
                definition, row.extractionId(), row.draftUpdatedAt());
    }
    private void checkText(String text, String field, int max) {
        if (text == null || text.isBlank()) throw ApiException.invalid(field, "不能为空或全为空白");
        if (text.codePointCount(0, text.length()) > max) {
            throw new ApiException(413, "PAYLOAD_TOO_LARGE", field + " 超过允许的字符数");
        }
    }
    private static ApiException conflict() {
        return new ApiException(409, "VERSION_CONFLICT", "草稿已被修改，请重新读取后合并");
    }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot encode exercise", error); }
    }
    private <T> T decode(String value, Class<T> type) {
        try { return mapper.readValue(value, type); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot read exercise", error); }
    }
    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
