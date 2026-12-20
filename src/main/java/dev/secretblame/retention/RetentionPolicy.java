package dev.secretblame.retention;

import dev.secretblame.recorder.StoredRevision;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Decides which revisions to delete: per Secret, everything beyond the newest
 * {@code keep} and everything older than {@code maxAge}. The newest revision of
 * a Secret is always kept, so no Secret ever loses its entire history.
 */
public record RetentionPolicy(int keep, Duration maxAge) {

    public RetentionPolicy {
        if (keep < 1) {
            throw new IllegalArgumentException("keep must be at least 1");
        }
        if (maxAge.isNegative() || maxAge.isZero()) {
            throw new IllegalArgumentException("maxAge must be positive");
        }
    }

    public List<StoredRevision> expired(List<StoredRevision> revisions, Instant now) {
        Instant cutoff = now.minus(maxAge);
        Map<List<String>, List<StoredRevision>> bySecret = revisions.stream()
                .collect(Collectors.groupingBy(r -> List.of(r.namespace(), r.secretName())));

        List<StoredRevision> expired = new ArrayList<>();
        for (List<StoredRevision> history : bySecret.values()) {
            List<StoredRevision> newestFirst = history.stream()
                    .sorted(Comparator.comparing(StoredRevision::timestamp).reversed())
                    .toList();
            for (int i = 1; i < newestFirst.size(); i++) {
                StoredRevision r = newestFirst.get(i);
                if (i >= keep || r.timestamp().isBefore(cutoff)) {
                    expired.add(r);
                }
            }
        }
        return expired;
    }
}
