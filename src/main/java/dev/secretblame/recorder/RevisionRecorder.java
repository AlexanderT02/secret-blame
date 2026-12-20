package dev.secretblame.recorder;

import dev.secretblame.admission.AdmissionReview.Request;
import dev.secretblame.admission.AdmissionReview.Secret;
import dev.secretblame.fingerprint.Change;
import dev.secretblame.fingerprint.Fingerprinter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Turns admission requests for Secrets into SecretRevision objects.
 * Never throws: a failed recording is logged, the Secret change still goes through.
 */
@Service
public class RevisionRecorder {

    public static final String GROUP = "secretblame.dev";
    public static final String VERSION = "v1alpha1";
    public static final String LABEL_KEY = GROUP + "/secret";

    private static final Logger log = LoggerFactory.getLogger(RevisionRecorder.class);
    private static final Pattern LABEL_VALUE = Pattern.compile("^[A-Za-z0-9]([-A-Za-z0-9_.]*[A-Za-z0-9])?$");

    private final Fingerprinter fingerprinter;
    private final RevisionStore store;
    private final Clock clock;
    private final MeterRegistry meters;
    private final Timer storeLatency;

    public RevisionRecorder(Fingerprinter fingerprinter, RevisionStore store, Clock clock, MeterRegistry meters) {
        this.fingerprinter = fingerprinter;
        this.store = store;
        this.clock = clock;
        this.meters = meters;
        this.storeLatency = Timer.builder("secretblame.store.latency")
                .description("Time to store a SecretRevision")
                .register(meters);
    }

    public void record(Request request) {
        Optional<SecretRevision> built = build(request);
        if (built.isEmpty()) {
            count("secretblame.revisions.skipped", "reason", request.isDryRun() ? "dry_run" : "no_change");
            return;
        }
        SecretRevision rev = built.get();
        Timer.Sample sample = Timer.start(meters);
        try {
            store.create(request.namespace(), toObject(request.namespace(), rev));
            count("secretblame.revisions.recorded", "operation", rev.operation());
            log.info("recorded ns={} secret={} op={} user={} changes={}", request.namespace(),
                    rev.secretName(), rev.operation(), rev.user() == null ? null : rev.user().username(),
                    rev.changes().size());
        } catch (Exception e) {
            count("secretblame.revisions.failed", "operation", rev.operation());
            log.error("recording failed ns={} secret={}", request.namespace(), rev.secretName(), e);
        } finally {
            sample.stop(storeLatency);
        }
    }

    private void count(String name, String tag, String value) {
        meters.counter(name, tag, value).increment();
    }

    /** Empty if there is nothing worth recording (dry run, metadata-only update). */
    Optional<SecretRevision> build(Request r) {
        if (r.isDryRun()) {
            return Optional.empty();
        }
        Secret oldS = r.oldObject();
        Secret newS = r.object();
        Map<String, String> before = fingerprinter.all(oldS == null ? Map.of() : oldS.dataOrEmpty());
        Map<String, String> after = fingerprinter.all(newS == null ? Map.of() : newS.dataOrEmpty());
        List<Change> changes = Fingerprinter.diff(before, after);

        boolean update = "UPDATE".equals(r.operation());
        boolean typeChanged = update && oldS != null && newS != null && !Objects.equals(oldS.type(), newS.type());
        if (update && changes.isEmpty() && !typeChanged) {
            return Optional.empty(); // labels/annotations only
        }

        return Optional.of(new SecretRevision(
                r.name(),
                r.operation(),
                r.userInfo(),
                r.options() == null ? null : r.options().fieldManager(),
                DateTimeFormatter.ISO_INSTANT.format(Instant.now(clock).truncatedTo(ChronoUnit.SECONDS)),
                typeChanged,
                changes,
                after,
                fingerprinter.keyId(),
                r.uid()));
    }

    static Map<String, Object> toObject(String namespace, SecretRevision rev) {
        Map<String, String> labels = new LinkedHashMap<>();
        if (rev.secretName().length() <= 63 && LABEL_VALUE.matcher(rev.secretName()).matches()) {
            labels.put(LABEL_KEY, rev.secretName());
        } else {
            // Names over 63 chars can't be label values; use a hash instead.
            labels.put(LABEL_KEY + "-hash", sha256Hex(rev.secretName()).substring(0, 40));
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("generateName", generateName(rev.secretName()));
        metadata.put("namespace", namespace);
        metadata.put("labels", labels);

        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("apiVersion", GROUP + "/" + VERSION);
        obj.put("kind", "SecretRevision");
        obj.put("metadata", metadata);
        obj.put("spec", rev);
        return obj;
    }

    private static String generateName(String secret) {
        String n = secret.toLowerCase(Locale.ROOT);
        if (n.length() > 200) {
            n = n.substring(0, 200);
        }
        return n.replaceAll("[-.]+$", "") + "-";
    }

    private static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
