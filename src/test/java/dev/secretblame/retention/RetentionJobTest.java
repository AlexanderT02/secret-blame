package dev.secretblame.retention;

import dev.secretblame.config.SecretBlameProperties;
import dev.secretblame.recorder.RevisionStore;
import dev.secretblame.recorder.StoredRevision;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RetentionJobTest {

    static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

    static StoredRevision rev(String name, int daysAgo) {
        return new StoredRevision("shop", name, "db", NOW.minus(Duration.ofDays(daysAgo)));
    }

    static class FakeStore implements RevisionStore {
        final List<StoredRevision> revisions = new ArrayList<>();
        String failOn;

        @Override
        public void create(String namespace, Map<String, Object> obj) {
        }

        @Override
        public List<StoredRevision> list() {
            return List.copyOf(revisions);
        }

        @Override
        public void delete(StoredRevision r) {
            if (r.name().equals(failOn)) {
                throw new IllegalStateException("forbidden");
            }
            revisions.remove(r);
        }
    }

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    RetentionJob job(FakeStore store, int keep) {
        var retention = new SecretBlameProperties.Retention(true, keep, Duration.ofDays(365),
                Duration.ofHours(1), Duration.ofMinutes(5));
        return new RetentionJob(store, new SecretBlameProperties("k", retention),
                Clock.fixed(NOW, ZoneOffset.UTC), meters);
    }

    @Test
    void deletesExpiredAndContinuesAfterAFailedDelete() {
        var store = new FakeStore();
        store.revisions.addAll(List.of(rev("db-1", 4), rev("db-2", 3), rev("db-3", 2), rev("db-4", 1)));
        store.failOn = "db-1";

        assertThat(job(store, 1).run()).isEqualTo(2);
        assertThat(store.revisions).extracting(StoredRevision::name).containsExactlyInAnyOrder("db-1", "db-4");
        assertThat(meters.counter("secretblame.retention.deleted").count()).isEqualTo(2);
        assertThat(meters.counter("secretblame.retention.failed").count()).isEqualTo(1);
    }
}
