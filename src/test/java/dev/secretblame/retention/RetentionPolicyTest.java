package dev.secretblame.retention;

import dev.secretblame.recorder.StoredRevision;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetentionPolicyTest {

    static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

    static StoredRevision rev(String ns, String secret, String name, int daysAgo) {
        return new StoredRevision(ns, secret + "-" + name, secret, NOW.minus(Duration.ofDays(daysAgo)));
    }

    @Test
    void keepsNewestNPerSecret() {
        var policy = new RetentionPolicy(2, Duration.ofDays(365));
        var a1 = rev("shop", "db", "1", 3);
        var a2 = rev("shop", "db", "2", 2);
        var a3 = rev("shop", "db", "3", 1);
        var other = rev("shop", "api", "1", 5);

        assertThat(policy.expired(List.of(a3, a1, other, a2), NOW)).containsExactly(a1);
    }

    @Test
    void deletesOldRevisionsButAlwaysKeepsTheNewest() {
        var policy = new RetentionPolicy(100, Duration.ofDays(30));
        var old1 = rev("shop", "db", "1", 400);
        var old2 = rev("shop", "db", "2", 300);
        var recent = rev("shop", "db", "3", 1);
        var lonelyOld = rev("shop", "api", "1", 400);

        assertThat(policy.expired(List.of(old1, old2, recent, lonelyOld), NOW))
                .containsExactlyInAnyOrder(old1, old2);
    }

    @Test
    void treatsSameSecretNameInOtherNamespaceSeparately() {
        var policy = new RetentionPolicy(1, Duration.ofDays(365));
        var shop = rev("shop", "db", "1", 2);
        var billing = rev("billing", "db", "1", 1);

        assertThat(policy.expired(List.of(shop, billing), NOW)).isEmpty();
    }

    @Test
    void rejectsInvalidLimits() {
        assertThatThrownBy(() -> new RetentionPolicy(0, Duration.ofDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetentionPolicy(1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
