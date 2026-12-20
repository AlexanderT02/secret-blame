package dev.secretblame.recorder;

import java.time.Instant;

/** The parts of a stored SecretRevision needed to manage it. */
public record StoredRevision(String namespace, String name, String secretName, Instant timestamp) {
}
