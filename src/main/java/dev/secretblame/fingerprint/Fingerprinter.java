package dev.secretblame.fingerprint;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reduces secret values to keyed HMAC-SHA256 fingerprints.
 *
 * <p>A plain SHA-256 would let anyone who can read the history brute-force
 * short passwords offline; with an HMAC they also need the cluster-local key.
 * Only the first 16 hex chars (64 bits) are kept: enough to tell versions apart.
 */
public final class Fingerprinter {

    private static final String ALGORITHM = "HmacSHA256";
    private static final byte[] KEY_ID_INPUT = "secret-blame/key-id".getBytes(StandardCharsets.UTF_8);

    private final SecretKeySpec key;
    private final String keyId;

    public Fingerprinter(byte[] key) {
        if (key == null || key.length < 32) {
            throw new IllegalArgumentException("HMAC key must be at least 32 bytes");
        }
        this.key = new SecretKeySpec(key.clone(), ALGORITHM);
        this.keyId = of(KEY_ID_INPUT).substring(0, 8);
    }

    /**
     * Identifies the HMAC key without revealing it. Fingerprints are only
     * comparable between revisions with the same key ID, so rotating the key
     * does not produce false rollbacks or hide real ones.
     */
    public String keyId() {
        return keyId;
    }

    public String of(byte[] value) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM); // Mac is not thread-safe: one per call.
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(value)).substring(0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    public Map<String, String> all(Map<String, byte[]> data) {
        Map<String, String> out = new TreeMap<>();
        data.forEach((k, v) -> out.put(k, of(v)));
        return out;
    }

    /** Changed keys between two fingerprint maps, sorted by key. */
    public static List<Change> diff(Map<String, String> before, Map<String, String> after) {
        List<Change> changes = new ArrayList<>();
        after.forEach((k, fp) -> {
            String old = before.get(k);
            if (old == null) {
                changes.add(new Change(k, ChangeType.ADDED));
            } else if (!old.equals(fp)) {
                changes.add(new Change(k, ChangeType.MODIFIED));
            }
        });
        before.keySet().stream()
                .filter(k -> !after.containsKey(k))
                .forEach(k -> changes.add(new Change(k, ChangeType.REMOVED)));
        changes.sort(Comparator.comparing(Change::key));
        return List.copyOf(changes);
    }
}
