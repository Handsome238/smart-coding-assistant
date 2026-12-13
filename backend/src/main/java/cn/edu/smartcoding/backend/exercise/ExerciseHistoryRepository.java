package cn.edu.smartcoding.backend.exercise;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Each immutable test version has one event, committed with the version itself. */
@Repository
public class ExerciseHistoryRepository {
    private final JdbcTemplate jdbc;

    public ExerciseHistoryRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Versions(long exerciseVersion, long testVersion) {}
    public record Item(String historyId, String eventType, long exerciseVersion, long testVersion,
                       Versions restoredFrom, Instant createdAt) {}

    public void append(String exerciseId, String eventType, long exerciseVersion, long testVersion,
                       Versions restoredFrom, Instant now) {
        // Versions increase under the draft lock. Preserve that order when the clock
        // returns identical timestamps, without changing the public cursor contract.
        String historyId = String.format(java.util.Locale.ROOT, "eh-v%016d-%s", testVersion, UUID.randomUUID());
        jdbc.update("""
                INSERT INTO exercise_history
                    (history_id, exercise_id, event_type, exercise_version, test_version,
                     restored_from_exercise_version, restored_from_test_version, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, historyId, exerciseId, eventType, exerciseVersion, testVersion,
                restoredFrom == null ? null : restoredFrom.exerciseVersion(),
                restoredFrom == null ? null : restoredFrom.testVersion(), Timestamp.from(now));
    }

    public List<Item> list(String owner, String exerciseId, int limit, ExerciseHistoryCursor.Anchor anchor) {
        var sql = new StringBuilder("""
                SELECT h.history_id, h.event_type, h.exercise_version, h.test_version,
                       h.restored_from_exercise_version, h.restored_from_test_version, h.created_at
                FROM exercise_history h JOIN exercise e ON e.exercise_id = h.exercise_id
                WHERE e.owner_learner_id = ? AND h.exercise_id = ?
                """);
        var args = new ArrayList<Object>();
        args.add(owner); args.add(exerciseId);
        if (anchor != null) {
            sql.append(" AND (h.created_at < ? OR (h.created_at = ? AND h.history_id < ?))");
            args.add(Timestamp.from(anchor.createdAt()));
            args.add(Timestamp.from(anchor.createdAt()));
            args.add(anchor.historyId());
        }
        sql.append(" ORDER BY h.created_at DESC, h.history_id DESC LIMIT ?");
        args.add(limit + 1);
        return jdbc.query(sql.toString(), (rs, n) -> {
            Long fromExercise = rs.getObject("restored_from_exercise_version", Long.class);
            Versions restoredFrom = fromExercise == null ? null
                    : new Versions(fromExercise, rs.getLong("restored_from_test_version"));
            return new Item(rs.getString("history_id"), rs.getString("event_type"),
                    rs.getLong("exercise_version"), rs.getLong("test_version"), restoredFrom,
                    rs.getTimestamp("created_at").toInstant());
        }, args.toArray());
    }
}
