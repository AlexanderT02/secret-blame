package dev.secretblame.recorder;

import java.util.Map;

/** Persists a SecretRevision object (as a plain map) in a namespace. */
public interface RevisionStore {

    void create(String namespace, Map<String, Object> revisionObject) throws Exception;
}
