package cn.edu.smartcoding.backend;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Upgrade a populated V3 database, not just an empty schema created by Spring Boot. */
class ExerciseHistoryMigrationTest {
    private static final Instant FIRST = Instant.parse("2026-12-01T08:00:00.123456Z");
    private static final Instant SECOND = FIRST.plusSeconds(60);

    @Test
    void populatedV3UpgradeBackfillsHistoryWithoutChangingAnyExistingSnapshot() {
        var fixture = populatedV3();
        JdbcTemplate jdbc = fixture.jdbc();
        var definitions = jdbc.queryForList("SELECT * FROM exercise_version ORDER BY exercise_id, exercise_version");
        var testSets = jdbc.queryForList("SELECT * FROM personal_test_version ORDER BY exercise_id, test_version");
        var cases = jdbc.queryForList("SELECT * FROM test_case ORDER BY exercise_id, test_version, position_index");
        var drafts = jdbc.queryForList("SELECT * FROM exercise_draft ORDER BY exercise_id");
        var resources = jdbc.queryForList("SELECT * FROM exercise ORDER BY exercise_id");

        Flyway upgraded = Flyway.configure().dataSource(fixture.source()).locations("classpath:db/migration").target("4").load();
        assertThat(upgraded.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(upgraded.info().current().getVersion().getVersion()).isEqualTo("4");
        assertThat(jdbc.queryForList("SELECT * FROM exercise_version ORDER BY exercise_id, exercise_version")).isEqualTo(definitions);
        assertThat(jdbc.queryForList("SELECT * FROM personal_test_version ORDER BY exercise_id, test_version")).isEqualTo(testSets);
        assertThat(jdbc.queryForList("SELECT * FROM test_case ORDER BY exercise_id, test_version, position_index")).isEqualTo(cases);
        assertThat(jdbc.queryForList("SELECT * FROM exercise_draft ORDER BY exercise_id")).isEqualTo(drafts);
        assertThat(jdbc.queryForList("SELECT * FROM exercise ORDER BY exercise_id")).isEqualTo(resources);

        var history = jdbc.query("""
                SELECT history_id, exercise_id, event_type, exercise_version, test_version,
                       restored_from_exercise_version, restored_from_test_version, created_at
                FROM exercise_history ORDER BY exercise_id, test_version
                """, (rs, n) -> new MigratedEvent(rs.getString("history_id"), rs.getString("exercise_id"),
                rs.getString("event_type"), rs.getLong("exercise_version"), rs.getLong("test_version"),
                rs.getObject("restored_from_exercise_version"), rs.getObject("restored_from_test_version"),
                rs.getTimestamp("created_at").toInstant()));
        assertThat(history).hasSize(3);
        assertThat(history.stream().map(MigratedEvent::id)).doesNotHaveDuplicates()
                .allSatisfy(id -> assertThat(id).matches("[A-Za-z0-9_-]{1,64}"));
        assertThat(history.stream().map(MigratedEvent::type)).containsExactly("CONFIRMED", "DEFINITION_UPDATED", "CONFIRMED");
        assertThat(history.stream().map(MigratedEvent::exerciseId)).containsExactly("ex-a", "ex-a", "ex-b");
        assertThat(history.stream().map(MigratedEvent::exerciseVersion)).containsExactly(1L, 2L, 1L);
        assertThat(history.stream().map(MigratedEvent::testVersion)).containsExactly(1L, 2L, 1L);
        assertThat(history.stream().map(MigratedEvent::createdAt)).containsExactly(FIRST, SECOND, FIRST);
        assertThat(history).allSatisfy(event -> {
            assertThat(event.fromExercise()).isNull();
            assertThat(event.fromTest()).isNull();
        });
        assertThat(upgraded.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_history", Integer.class)).isEqualTo(3);
    }

    @Test
    void upgradedHistoryForeignKeysRequireAnExactRestoreSourceInTheSameExercise() {
        var fixture = populatedV3();
        Flyway.configure().dataSource(fixture.source()).locations("classpath:db/migration").load().migrate();
        JdbcTemplate jdbc = fixture.jdbc();
        // New targets have no history yet. Existing source pairs are A:1/1, A:2/2 and B:1/1.
        insertVersion(jdbc, "ex-a", 3, 3, SECOND.plusSeconds(60));
        insertVersion(jdbc, "ex-b", 2, 3, SECOND.plusSeconds(60));
        assertThatThrownBy(() -> insertRestoredEvent(jdbc, "eh-wrong-pair", "ex-a", 3, 3, 1, 2))
                .isInstanceOf(DataIntegrityViolationException.class);
        // 2/2 exists for A, but must not be accepted as B's restore source.
        assertThatThrownBy(() -> insertRestoredEvent(jdbc, "eh-wrong-exercise", "ex-b", 2, 3, 2, 2))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_history", Integer.class)).isEqualTo(3);
        insertRestoredEvent(jdbc, "eh-valid", "ex-a", 3, 3, 1, 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM exercise_history WHERE event_type = 'RESTORED'", Integer.class))
                .isEqualTo(1);
    }

    private Fixture populatedV3() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:history-upgrade-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(source).locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("3")).load().migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                INSERT INTO learner_session
                    (session_id, learner_id, display_name, token_hash, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, "session-migration", "learner-migration", "Migration learner", "a".repeat(64),
                Timestamp.from(FIRST), Timestamp.from(FIRST.plusSeconds(86400)));
        for (String id : List.of("ex-a", "ex-b")) {
            int currentVersion = id.equals("ex-a") ? 2 : 1;
            jdbc.update("""
                    INSERT INTO exercise (exercise_id, owner_learner_id, title, language, entry_mode, status,
                        current_exercise_version, current_test_version, created_at, updated_at)
                    VALUES (?, 'learner-migration', ?, 'java', 'JAVA_METHOD', 'CONFIRMED', ?, ?, ?, ?)
                    """, id, id, currentVersion, currentVersion, Timestamp.from(FIRST), Timestamp.from(SECOND));
            jdbc.update("""
                    INSERT INTO exercise_draft (exercise_id, draft_revision, title, raw_statement, definition_json, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, id, currentVersion + 1, "Unconfirmed candidate " + id, "Keep this draft intact.",
                    definition("Unconfirmed candidate " + id), Timestamp.from(SECOND));
            insertVersion(jdbc, id, 1, 1, FIRST);
        }
        insertVersion(jdbc, "ex-a", 2, 2, SECOND);
        return new Fixture(source, jdbc);
    }

    private void insertVersion(JdbcTemplate jdbc, String id, long exerciseVersion, long testVersion, Instant at) {
        jdbc.update("""
                INSERT INTO exercise_version (exercise_id, exercise_version, source_draft_revision, definition_json, created_at)
                VALUES (?, ?, ?, ?, ?)
                """, id, exerciseVersion, exerciseVersion + 1, definition(id + " version " + exerciseVersion), Timestamp.from(at));
        jdbc.update("""
                INSERT INTO personal_test_version (exercise_id, test_version, exercise_version, created_at)
                VALUES (?, ?, ?, ?)
                """, id, testVersion, exerciseVersion, Timestamp.from(at));
        jdbc.update("""
                INSERT INTO test_case (exercise_id, test_version, case_id, position_index, case_json)
                VALUES (?, ?, 'uc-migration', 0, ?)
                """, id, testVersion, """
                {"caseId":"uc-migration","input":{"n":1},"expectedProvided":true,"expected":1,
                 "expectedSource":"USER","verificationStatus":"USER_CONFIRMED",
                 "comparator":{"type":"EXACT_JSON","ignoreOneFinalNewline":false},
                 "comparisonEligible":true,"suggestionId":null}
                """);
    }

    private void insertRestoredEvent(JdbcTemplate jdbc, String historyId, String id, long exerciseVersion,
                                     long testVersion, long sourceExercise, long sourceTest) {
        jdbc.update("""
                INSERT INTO exercise_history (history_id, exercise_id, event_type, exercise_version, test_version,
                    restored_from_exercise_version, restored_from_test_version, created_at)
                VALUES (?, ?, 'RESTORED', ?, ?, ?, ?, ?)
                """, historyId, id, exerciseVersion, testVersion, sourceExercise, sourceTest, Timestamp.from(SECOND.plusSeconds(60)));
    }

    private String definition(String title) {
        return """
                {"title":"%s","statement":"Return n.","entrySpec":{"mode":"JAVA_METHOD","className":"Solution",
                 "methodName":"identity","parameters":[{"name":"n","type":"int"}],"returnType":"int"},
                 "inputSchema":{"type":"object","properties":{"n":{"type":"integer","minimum":-10,"maximum":10}},
                 "required":["n"],"additionalProperties":false},"outputSchema":{"type":"integer","minimum":-10,"maximum":10},
                 "constraints":[],"constraintsConfirmed":true,"constraintSchema":null}
                """.formatted(title);
    }

    private record Fixture(DriverManagerDataSource source, JdbcTemplate jdbc) {}
    private record MigratedEvent(String id, String exerciseId, String type, long exerciseVersion,
                                 long testVersion, Object fromExercise, Object fromTest, Instant createdAt) {}
}
