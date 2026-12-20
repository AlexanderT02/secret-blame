package dev.secretblame.recorder;

import java.util.List;
import java.util.Map;

/** Persists and manages SecretRevision objects. */
public interface RevisionStore {

    /** Creates a SecretRevision (as a plain map) in a namespace. */
    void create(String namespace, Map<String, Object> revisionObject) throws Exception;

    /** All stored revisions, across namespaces. */
    List<StoredRevision> list() throws Exception;

    /** Deletes a revision; deleting one that is already gone is not an error. */
    void delete(StoredRevision revision) throws Exception;
}
