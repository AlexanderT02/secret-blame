package dev.secretblame.fingerprint;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FingerprinterTest {

    static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void matchesReferenceHmac() {
        // hmac.new(KEY, b"hunter2", sha256).hexdigest()[:16]
        assertThat(new Fingerprinter(KEY).of(b("hunter2"))).isEqualTo("3920d54ec70f500e");
    }

    @Test
    void dependsOnKey() {
        byte[] other = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8);
        assertThat(new Fingerprinter(KEY).of(b("hunter2")))
                .isNotEqualTo(new Fingerprinter(other).of(b("hunter2")));
    }

    @Test
    void keyIdIsStablePerKeyAndDiffersBetweenKeys() {
        byte[] other = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8);
        assertThat(new Fingerprinter(KEY).keyId())
                .hasSize(8)
                .isEqualTo(new Fingerprinter(KEY).keyId())
                .isNotEqualTo(new Fingerprinter(other).keyId());
    }

    @Test
    void rejectsShortKey() {
        assertThatThrownBy(() -> new Fingerprinter(b("short")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void diffFindsAddedRemovedModified() {
        Fingerprinter f = new Fingerprinter(KEY);
        var before = f.all(Map.of("HOST", b("db"), "PASSWORD", b("old"), "LEGACY", b("x")));
        var after = f.all(Map.of("HOST", b("db"), "PASSWORD", b("new"), "API_KEY", b("k")));

        assertThat(Fingerprinter.diff(before, after)).containsExactly(
                new Change("API_KEY", ChangeType.ADDED),
                new Change("LEGACY", ChangeType.REMOVED),
                new Change("PASSWORD", ChangeType.MODIFIED));
    }
}
