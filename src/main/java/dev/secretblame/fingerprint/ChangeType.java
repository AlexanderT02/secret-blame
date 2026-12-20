package dev.secretblame.fingerprint;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

public enum ChangeType {
    ADDED, REMOVED, MODIFIED;

    /** Serialized lowercase, as the CRD schema expects. */
    @JsonValue
    public String json() {
        return name().toLowerCase(Locale.ROOT);
    }
}
