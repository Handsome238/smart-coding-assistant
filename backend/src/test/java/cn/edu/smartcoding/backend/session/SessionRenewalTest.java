package cn.edu.smartcoding.backend.session;

import cn.edu.smartcoding.backend.config.AppProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SessionRenewalTest {
    @Test
    void olderConcurrentRequestCannotShortenExpiryAndReturnsTheStoredExpiry() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:session-renewal-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(source).locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("1")).load().migrate();
        var jdbc = new PausingJdbcTemplate(source);
        var clock = mock(Clock.class);
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        var currentTime = new AtomicReference<>(start);
        when(clock.instant()).thenAnswer(call -> currentTime.get());
        var properties = new AppProperties(new AppProperties.Security(Duration.ofDays(30), Duration.ofDays(1), 120), null, null);
        var service = new SessionService(jdbc, new TransactionTemplate(new DataSourceTransactionManager(source)),
                new ObjectMapper().findAndRegisterModules(), properties, clock);
        var session = service.create("renewal-client", "renewal-create", new CreateSessionRequest("Renewal"));
        String authorization = "Bearer " + session.accessToken();
        currentTime.set(start.plusSeconds(60));
        jdbc.pauseEarlier = true;
        try (var executor = Executors.newSingleThreadExecutor(task -> new Thread(task, "earlier-renewal"))) {
            var earlier = executor.submit(() -> service.authenticate(authorization));
            try {
                assertThat(jdbc.atUpdate.await(5, TimeUnit.SECONDS)).isTrue();
                Instant later = start.plusSeconds(3600);
                currentTime.set(later);
                var newerResponse = service.authenticate(authorization);
                Instant expectedExpiry = later.plus(Duration.ofDays(30));
                assertThat(newerResponse.expiresAt()).isEqualTo(expectedExpiry);
                jdbc.releaseEarlier.countDown();
                assertThat(earlier.get(5, TimeUnit.SECONDS).expiresAt()).isEqualTo(expectedExpiry);
                Instant stored = jdbc.queryForObject("SELECT expires_at FROM learner_session WHERE session_id = ?",
                        (rs, row) -> rs.getTimestamp("expires_at").toInstant(), session.sessionId());
                assertThat(stored).isEqualTo(expectedExpiry);
            } finally {
                jdbc.releaseEarlier.countDown();
            }
        }
    }

    /** Pause after the first request computed expiry but before its update acquires the row lock. */
    private static final class PausingJdbcTemplate extends JdbcTemplate {
        final CountDownLatch atUpdate = new CountDownLatch(1);
        final CountDownLatch releaseEarlier = new CountDownLatch(1);
        volatile boolean pauseEarlier;

        PausingJdbcTemplate(DataSource source) { super(source); }

        @Override
        public int update(String sql, Object... args) {
            if (pauseEarlier && Thread.currentThread().getName().equals("earlier-renewal")
                    && sql.stripLeading().startsWith("UPDATE learner_session SET expires_at")) {
                atUpdate.countDown();
                try {
                    if (!releaseEarlier.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Renewal test release timed out");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Renewal test interrupted", error);
                }
            }
            return super.update(sql, args);
        }
    }
}
