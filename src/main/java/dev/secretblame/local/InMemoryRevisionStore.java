package dev.secretblame.local;

import dev.secretblame.recorder.RevisionStore;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** "local" profile: keeps revisions in memory instead of writing them to the API server. */
@Component
@Profile("local")
public class InMemoryRevisionStore implements RevisionStore {

    private final List<Map<String, Object>> revisions = new CopyOnWriteArrayList<>();

    @Override
    public void create(String namespace, Map<String, Object> revisionObject) {
        revisions.add(revisionObject);
    }

    public List<Map<String, Object>> all() {
        return List.copyOf(revisions);
    }

    public void clear() {
        revisions.clear();
    }
}
