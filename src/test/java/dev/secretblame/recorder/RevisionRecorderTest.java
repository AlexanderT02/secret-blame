package dev.secretblame.recorder;

import dev.secretblame.admission.AdmissionReview;
import dev.secretblame.admission.AdmissionReview.Options;
import dev.secretblame.admission.AdmissionReview.Request;
import dev.secretblame.admission.AdmissionReview.Secret;
import dev.secretblame.admission.AdmissionReview.UserInfo;
import dev.secretblame.fingerprint.Change;
import dev.secretblame.fingerprint.ChangeType;
import dev.secretblame.fingerprint.Fingerprinter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RevisionRecorderTest {

    static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-20T20:40:00.123Z"), ZoneOffset.UTC);
    static final JsonMapper JSON = JsonMapper.builder().build();

    static class FakeStore implements RevisionStore {
        final List<String> namespaces = new ArrayList<>();
        final List<Map<String, Object>> objects = new ArrayList<>();

        @Override
        public void create(String namespace, Map<String, Object> obj) {
            namespaces.add(namespace);
            objects.add(obj);
        }

        @Override
        public List<StoredRevision> list() {
            return List.of();
        }

        @Override
        public void delete(StoredRevision revision) {
        }
    }

    static Secret secret(String password) {
        return new Secret("Opaque", Map.of(
                "HOST", "db".getBytes(StandardCharsets.UTF_8),
                "PASSWORD", password.getBytes(StandardCharsets.UTF_8)));
    }

    static Request request(String op, Secret oldS, Secret newS, boolean dryRun) {
        return new Request("uid-1", "db-creds", "shop", op,
                new UserInfo("alice@corp.example", List.of("devs")),
                newS, oldS, dryRun, new Options("kubectl-edit"));
    }

    final FakeStore store = new FakeStore();
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final RevisionRecorder recorder = new RevisionRecorder(new Fingerprinter(KEY), store, CLOCK, meters);

    @Test
    void recordsUpdateWithUserAndChangedKeysButNoValues() {
        recorder.record(request("UPDATE", secret("old-pw"), secret("new-pw"), false));

        assertThat(store.namespaces).containsExactly("shop");
        String json = JSON.writeValueAsString(store.objects.getFirst());
        assertThat(json)
                .contains("\"apiVersion\":\"secretblame.dev/v1alpha1\"")
                .contains("\"secretblame.dev/secret\":\"db-creds\"")
                .contains("\"generateName\":\"db-creds-\"")
                .contains("\"username\":\"alice@corp.example\"")
                .contains("\"fieldManager\":\"kubectl-edit\"")
                .contains("\"timestamp\":\"2026-12-20T20:40:00Z\"")
                .contains("{\"key\":\"PASSWORD\",\"change\":\"modified\"}")
                .contains("\"keyId\":\"" + new Fingerprinter(KEY).keyId() + "\"")
                // never the value, neither plain nor base64
                .doesNotContain("new-pw").doesNotContain("old-pw")
                .doesNotContain("bmV3LXB3").doesNotContain("b2xkLXB3");
    }

    @Test
    void skipsDryRunAndMetadataOnlyUpdates() {
        recorder.record(request("UPDATE", secret("a"), secret("b"), true));
        recorder.record(request("UPDATE", secret("a"), secret("a"), false));
        assertThat(store.objects).isEmpty();
        assertThat(meters.counter("secretblame.revisions.skipped", "reason", "dry_run").count()).isEqualTo(1);
        assertThat(meters.counter("secretblame.revisions.skipped", "reason", "no_change").count()).isEqualTo(1);
    }

    @Test
    void countsRecordedAndFailedRevisions() {
        recorder.record(request("UPDATE", secret("a"), secret("b"), false));
        assertThat(meters.counter("secretblame.revisions.recorded", "operation", "UPDATE").count()).isEqualTo(1);

        var failing = new RevisionRecorder(new Fingerprinter(KEY), new FakeStore() {
            @Override
            public void create(String namespace, Map<String, Object> obj) {
                throw new IllegalStateException("API server down");
            }
        }, CLOCK, meters);
        failing.record(request("UPDATE", secret("a"), secret("b"), false)); // must not throw
        assertThat(meters.counter("secretblame.revisions.failed", "operation", "UPDATE").count()).isEqualTo(1);
        assertThat(meters.timer("secretblame.store.latency").count()).isEqualTo(2);
    }

    @Test
    void recordsCreateAndDelete() {
        SecretRevision created = recorder.build(request("CREATE", null, secret("a"), false)).orElseThrow();
        assertThat(created.changes()).extracting(Change::change).containsOnly(ChangeType.ADDED);

        SecretRevision deleted = recorder.build(request("DELETE", secret("a"), null, false)).orElseThrow();
        assertThat(deleted.changes()).hasSize(2).extracting(Change::change).containsOnly(ChangeType.REMOVED);
        assertThat(deleted.fingerprints()).isEmpty();
    }

    @Test
    void longNamesGetHashLabel() {
        String longName = "x".repeat(80);
        var rev = new SecretRevision(longName, "CREATE", null, null, "t", false, List.of(), Map.of(), "k", "u");
        @SuppressWarnings("unchecked")
        var labels = (Map<String, String>) ((Map<String, Object>) RevisionRecorder.toObject("ns", rev).get("metadata")).get("labels");
        assertThat(labels).containsOnlyKeys("secretblame.dev/secret-hash");
        assertThat(labels.values().iterator().next()).hasSize(40);
    }

    @Test
    void parsesRealAdmissionReviewJson() {
        // data values are base64; DELETE has "object": null
        String body = """
                {"apiVersion":"admission.k8s.io/v1","kind":"AdmissionReview","request":{
                  "uid":"abc","name":"db-creds","namespace":"shop","operation":"DELETE",
                  "userInfo":{"username":"bob","groups":["ops"],"extra":{"x":["y"]}},
                  "object":null,
                  "oldObject":{"apiVersion":"v1","kind":"Secret","type":"Opaque","data":{"PASSWORD":"aHVudGVyMg=="}},
                  "dryRun":false,"options":{"kind":"DeleteOptions","apiVersion":"meta.k8s.io/v1"}}}
                """;
        AdmissionReview review = JSON.readValue(body, AdmissionReview.class);
        assertThat(review.request().object()).isNull();
        assertThat(new String(review.request().oldObject().data().get("PASSWORD"), StandardCharsets.UTF_8))
                .isEqualTo("hunter2");

        recorder.record(review.request());
        assertThat(store.objects).hasSize(1);
    }

    @Test
    void responseAllowsAndEchoesUid() {
        String json = JSON.writeValueAsString(AdmissionReview.allow("abc"));
        assertThat(json).isEqualTo(
                "{\"apiVersion\":\"admission.k8s.io/v1\",\"kind\":\"AdmissionReview\",\"response\":{\"uid\":\"abc\",\"allowed\":true}}");
    }
}
