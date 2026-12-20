package dev.secretblame.local;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** "local" profile only: shows what would have been stored as SecretRevision objects. */
@RestController
@Profile("local")
public class LocalRevisionController {

    private final InMemoryRevisionStore store;

    public LocalRevisionController(InMemoryRevisionStore store) {
        this.store = store;
    }

    @GetMapping("/revisions")
    public List<Map<String, Object>> revisions(@RequestParam(required = false) String namespace) {
        return store.all().stream()
                .filter(r -> namespace == null
                        || namespace.equals(((Map<?, ?>) r.get("metadata")).get("namespace")))
                .toList();
    }

    @DeleteMapping("/revisions")
    public void clear() {
        store.clear();
    }
}
