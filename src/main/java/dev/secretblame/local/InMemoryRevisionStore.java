package dev.secretblame.local;

import dev.secretblame.recorder.RevisionStore;
import dev.secretblame.recorder.SecretRevision;
import dev.secretblame.recorder.StoredRevision;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** "local" profile: keeps revisions in memory instead of writing them to the API server. */
@Component
@Profile("local")
public class InMemoryRevisionStore implements RevisionStore {

    private final List<Map<String, Object>> revisions = new CopyOnWriteArrayList<>();
    private final AtomicLong sequence = new AtomicLong();

    @Override
    @SuppressWarnings("unchecked")
    public void create(String namespace, Map<String, Object> revisionObject) {
        // Assign a name the way the API server does for generateName.
        Map<String, Object> obj = new LinkedHashMap<>(revisionObject);
        Map<String, Object> metadata = new LinkedHashMap<>((Map<String, Object>) obj.get("metadata"));
        metadata.put("name", metadata.get("generateName") + Long.toString(sequence.incrementAndGet()));
        obj.put("metadata", metadata);
        revisions.add(obj);
    }

    @Override
    public List<StoredRevision> list() {
        return revisions.stream().map(InMemoryRevisionStore::toStored).toList();
    }

    @Override
    public void delete(StoredRevision revision) {
        revisions.removeIf(r -> toStored(r).equals(revision));
    }

    public List<Map<String, Object>> all() {
        return List.copyOf(revisions);
    }

    public void clear() {
        revisions.clear();
    }

    private static StoredRevision toStored(Map<String, Object> obj) {
        Map<?, ?> metadata = (Map<?, ?>) obj.get("metadata");
        SecretRevision spec = (SecretRevision) obj.get("spec"); // as built by RevisionRecorder.toObject
        return new StoredRevision((String) metadata.get("namespace"), (String) metadata.get("name"),
                spec.secretName(), Instant.parse(spec.timestamp()));
    }
}
