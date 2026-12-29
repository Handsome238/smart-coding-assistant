package cn.edu.smartcoding.backend.exercise;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Resource lookups and write predicates both use the authenticated learner. */
@Repository
public class ExerciseRepository {
    private final JdbcTemplate jdbc;
    public ExerciseRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Row(String exerciseId, String owner, String title, String status,
                      Long exerciseVersion, Long testVersion, Instant lastPracticedAt,
                      String practiceStatus, Instant updatedAt, long revision, String draftTitle,
                      String rawStatement, String definitionJson, String extractionId, Instant draftUpdatedAt, String entryMode) {
        public ExerciseDtos.Summary summary() {
            return new ExerciseDtos.Summary(exerciseId, title, status, exerciseVersion, testVersion,
                    lastPracticedAt, practiceStatus, updatedAt);
        }
        public ExerciseCursor.Anchor anchor() {
            return new ExerciseCursor.Anchor(lastPracticedAt, updatedAt, exerciseId);
        }
    }
    public record Replay(String requestHash, String responseJson) {}
    private static final String SELECT = """
            SELECT e.exercise_id, e.owner_learner_id, e.title, e.status, e.entry_mode,
                   e.current_exercise_version, e.current_test_version, e.last_practiced_at,
                   e.practice_status, e.updated_at, d.draft_revision, d.title AS draft_title,
                   d.raw_statement, d.definition_json, d.extraction_id, d.updated_at AS draft_updated_at
            FROM exercise e JOIN exercise_draft d ON d.exercise_id = e.exercise_id
            """;

    public Optional<Row> findOwned(String owner, String id) {
        return jdbc.query(SELECT + " WHERE e.owner_learner_id = ? AND e.exercise_id = ?",
                (rs, n) -> row(rs), owner, id).stream().findFirst();
    }

    public List<Row> list(String owner, ExerciseQuery.ListQuery query, ExerciseCursor.Anchor anchor) {
        var sql = new StringBuilder(SELECT).append(" WHERE e.owner_learner_id = ?");
        var args = new ArrayList<Object>();
        args.add(owner);
        if (query.status() != null) {
            sql.append(" AND e.status = ?"); args.add(query.status());
        }
        if (query.q() != null) {
            // Literal matching, including percent, underscore and backslash, on H2 and PostgreSQL.
            sql.append(" AND POSITION(? IN e.title) > 0"); args.add(query.q());
        }
        if (anchor != null) {
            if (anchor.lastPracticedAt() == null) {
                sql.append(" AND e.last_practiced_at IS NULL AND (");
            } else {
                sql.append(" AND (e.last_practiced_at < ? OR e.last_practiced_at IS NULL OR (e.last_practiced_at = ? AND (");
                args.add(Timestamp.from(anchor.lastPracticedAt()));
                args.add(Timestamp.from(anchor.lastPracticedAt()));
            }
            sql.append("e.updated_at < ? OR (e.updated_at = ? AND e.exercise_id < ?))");
            args.add(Timestamp.from(anchor.updatedAt())); args.add(Timestamp.from(anchor.updatedAt()));
            args.add(anchor.exerciseId());
            if (anchor.lastPracticedAt() != null) sql.append("))");
        }
        sql.append(" ORDER BY e.last_practiced_at DESC NULLS LAST, e.updated_at DESC, e.exercise_id DESC LIMIT ?");
        args.add(query.limit() + 1);
        return jdbc.query(sql.toString(), (rs, n) -> row(rs), args.toArray());
    }

    public void insert(String owner, ExerciseDtos.CreateRequest request, ExerciseDtos.Created created) {
        Timestamp now = Timestamp.from(created.createdAt());
        jdbc.update("""
                INSERT INTO exercise (exercise_id, owner_learner_id, title, language, entry_mode,
                    status, practice_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'DRAFT', 'NOT_STARTED', ?, ?)
                """, created.exerciseId(), owner, request.title(), request.language(), request.entryMode(), now, now);
        jdbc.update("""
                INSERT INTO exercise_draft (exercise_id, draft_revision, title, raw_statement, updated_at)
                VALUES (?, 1, ?, ?, ?)
                """, created.exerciseId(), request.title(), request.rawStatement(), now);
    }

    public int updateDraft(String owner, String id, ExerciseDtos.UpdateRequest update, String definitionJson, Instant now) {
        return jdbc.update("""
                UPDATE exercise_draft SET draft_revision = draft_revision + 1, title = ?,
                    raw_statement = ?, definition_json = ?, extraction_id = ?, updated_at = ?
                WHERE exercise_id = ? AND draft_revision = ?
                  AND EXISTS (SELECT 1 FROM exercise e WHERE e.exercise_id = exercise_draft.exercise_id
                              AND e.owner_learner_id = ?)
                """, update.title(), update.rawStatement(), definitionJson, update.extractionId(),
                Timestamp.from(now), id, update.baseDraftRevision(), owner);
    }

    public void touchResource(String owner, String id, String title, Instant now) {
        // Confirmed titles and immutable version pointers must not be overwritten by draft edits.
        jdbc.update("""
                UPDATE exercise SET title = CASE WHEN status = 'DRAFT' THEN ? ELSE title END,
                    updated_at = ? WHERE exercise_id = ? AND owner_learner_id = ?
                """, title, Timestamp.from(now), id, owner);
    }

    public Optional<Replay> replay(String owner, String key, Instant now) {
        jdbc.update("DELETE FROM exercise_creation_requests WHERE owner_learner_id = ? AND expires_at <= ?",
                owner, Timestamp.from(now));
        return jdbc.query("""
                SELECT request_hash, response_json FROM exercise_creation_requests
                WHERE owner_learner_id = ? AND idempotency_key = ?
                """, (rs, n) -> new Replay(rs.getString("request_hash"), rs.getString("response_json")),
                owner, key).stream().findFirst();
    }

    public void saveReplay(String owner, String key, String hash, String response, Instant expiresAt) {
        jdbc.update("""
                INSERT INTO exercise_creation_requests
                  (owner_learner_id, idempotency_key, request_hash, response_json, http_status, expires_at)
                VALUES (?, ?, ?, ?, 201, ?)
                """, owner, key, hash, response, Timestamp.from(expiresAt));
    }

    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getString("exercise_id"), rs.getString("owner_learner_id"), rs.getString("title"),
                rs.getString("status"), rs.getObject("current_exercise_version", Long.class),
                rs.getObject("current_test_version", Long.class), instant(rs, "last_practiced_at"),
                rs.getString("practice_status"), instant(rs, "updated_at"), rs.getLong("draft_revision"),
                rs.getString("draft_title"), rs.getString("raw_statement"), rs.getString("definition_json"),
                rs.getString("extraction_id"), instant(rs, "draft_updated_at"), rs.getString("entry_mode"));
    }
    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
