package cn.edu.smartcoding.backend.exercise;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Confirmed snapshots are insert-only; all mutations belong to the enclosing service transaction. */
@Repository
public class ExerciseConfirmationRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public ExerciseConfirmationRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record Snapshot(ExerciseDefinition definition, ExerciseTestCases.TestSet testSet, long sourceDraftRevision) {}
    public record Versions(long exercise, long tests) {}
    public record Replay(String requestHash, String responseJson) {}

    public boolean lockOwnedDraft(String owner, String id) {
        // The draft row is also the first row locked by the existing CAS draft update.
        // Locking in this order makes confirm/edit races settle before reading the candidate.
        return !jdbc.query("""
                SELECT d.exercise_id FROM exercise_draft d
                WHERE d.exercise_id = ? AND EXISTS (
                  SELECT 1 FROM exercise e WHERE e.exercise_id = d.exercise_id AND e.owner_learner_id = ?)
                FOR UPDATE
                """, (rs, n) -> rs.getString("exercise_id"), id, owner).isEmpty();
    }

    public Optional<Snapshot> snapshot(String owner, String id, long exerciseVersion, long testVersion) {
        var definitions = jdbc.query("""
                SELECT v.definition_json, v.source_draft_revision, t.created_at
                FROM exercise_version v
                JOIN personal_test_version t
                  ON t.exercise_id = v.exercise_id AND t.exercise_version = v.exercise_version
                JOIN exercise e ON e.exercise_id = v.exercise_id
                WHERE e.owner_learner_id = ? AND v.exercise_id = ?
                  AND v.exercise_version = ? AND t.test_version = ?
                """, (rs, n) -> new DefinitionAndTime(
                decode(rs.getString("definition_json"), ExerciseDefinition.class),
                rs.getTimestamp("created_at").toInstant(), rs.getLong("source_draft_revision")), owner, id, exerciseVersion, testVersion);
        if (definitions.isEmpty()) return Optional.empty();
        List<ExerciseTestCases.Stored> cases = jdbc.query("""
                SELECT case_json FROM test_case WHERE exercise_id = ? AND test_version = ?
                ORDER BY position_index
                """, (rs, n) -> decode(rs.getString("case_json"), ExerciseTestCases.Stored.class), id, testVersion);
        var found = definitions.getFirst();
        return Optional.of(new Snapshot(found.definition(),
                new ExerciseTestCases.TestSet(testVersion, exerciseVersion, cases, found.createdAt()), found.sourceDraftRevision()));
    }

    public Versions latest(String id) {
        Long exercise = jdbc.queryForObject(
                "SELECT COALESCE(MAX(exercise_version), 0) FROM exercise_version WHERE exercise_id = ?", Long.class, id);
        Long tests = jdbc.queryForObject(
                "SELECT COALESCE(MAX(test_version), 0) FROM personal_test_version WHERE exercise_id = ?", Long.class, id);
        return new Versions(exercise, tests);
    }

    public void insert(String id, long draftRevision, ExerciseDefinition definition,
                       ExerciseTestCases.TestSet tests) {
        Timestamp now = Timestamp.from(tests.createdAt());
        jdbc.update("""
                INSERT INTO exercise_version
                    (exercise_id, exercise_version, source_draft_revision, definition_json, created_at)
                VALUES (?, ?, ?, ?, ?)
                """, id, tests.exerciseVersion(), draftRevision, json(definition), now);
        insertTests(id, tests);
    }

    public void insertTests(String id, ExerciseTestCases.TestSet tests) {
        Timestamp now = Timestamp.from(tests.createdAt());
        jdbc.update("""
                INSERT INTO personal_test_version (exercise_id, test_version, exercise_version, created_at)
                VALUES (?, ?, ?, ?)
                """, id, tests.testVersion(), tests.exerciseVersion(), now);
        for (int i = 0; i < tests.cases().size(); i++) {
            var test = tests.cases().get(i);
            jdbc.update("""
                    INSERT INTO test_case (exercise_id, test_version, case_id, position_index, case_json)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, tests.testVersion(), test.caseId(), i, json(test));
        }
    }

    public int advance(String owner, String id, Long baseExerciseVersion, Long baseTestVersion,
                        ExerciseDefinition definition, ExerciseTestCases.TestSet tests) {
        var sql = new StringBuilder("""
                UPDATE exercise SET status = 'CONFIRMED', title = ?, entry_mode = ?,
                    current_exercise_version = ?, current_test_version = ?,
                    practice_status = 'NOT_STARTED', updated_at = ?
                WHERE exercise_id = ? AND owner_learner_id = ?
                """);
        var args = new ArrayList<Object>();
        args.add(definition.title()); args.add(definition.entrySpec().mode());
        args.add(tests.exerciseVersion()); args.add(tests.testVersion());
        args.add(Timestamp.from(tests.createdAt())); args.add(id); args.add(owner);
        if (baseExerciseVersion == null) {
            sql.append(" AND current_exercise_version IS NULL AND current_test_version IS NULL");
        } else {
            sql.append(" AND current_exercise_version = ? AND current_test_version = ?");
            args.add(baseExerciseVersion); args.add(baseTestVersion);
        }
        return jdbc.update(sql.toString(), args.toArray());
    }

    public Optional<Replay> replay(String owner, String id, String key, Instant now) {
        return replayIn("exercise_confirmation_requests", owner, id, key, now);
    }

    public Optional<Replay> restoreReplay(String owner, String id, String key, Instant now) {
        return replayIn("exercise_restore_requests", owner, id, key, now);
    }

    // Table names are fixed by the two private call sites, never supplied by a request.
    private Optional<Replay> replayIn(String table, String owner, String id, String key, Instant now) {
        jdbc.update("DELETE FROM " + table + " WHERE owner_learner_id = ? AND exercise_id = ? AND expires_at <= ?",
                owner, id, Timestamp.from(now));
        return jdbc.query("SELECT request_hash, response_json FROM " + table
                        + " WHERE owner_learner_id = ? AND exercise_id = ? AND idempotency_key = ?",
                (rs, n) -> new Replay(rs.getString("request_hash"), rs.getString("response_json")),
                owner, id, key).stream().findFirst();
    }

    public void saveReplay(String owner, String id, String key, String hash,
                            ExerciseDtos.Confirmed response, Instant expiresAt) {
        saveReplayIn("exercise_confirmation_requests", owner, id, key, hash, response, expiresAt);
    }

    public void saveRestoreReplay(String owner, String id, String key, String hash,
                                  ExerciseDtos.Restored response, Instant expiresAt) {
        saveReplayIn("exercise_restore_requests", owner, id, key, hash, response, expiresAt);
    }

    private void saveReplayIn(String table, String owner, String id, String key, String hash,
                             Object response, Instant expiresAt) {
        jdbc.update("INSERT INTO " + table
                + " (owner_learner_id, exercise_id, idempotency_key, request_hash, response_json, http_status, expires_at)"
                + " VALUES (?, ?, ?, ?, ?, 201, ?)", owner, id, key, hash, json(response), Timestamp.from(expiresAt));
    }

    private record DefinitionAndTime(ExerciseDefinition definition, Instant createdAt, long sourceDraftRevision) {}
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot encode confirmed version", error); }
    }
    private <T> T decode(String value, Class<T> type) {
        try { return mapper.readValue(value, type); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot read confirmed version", error); }
    }
}
