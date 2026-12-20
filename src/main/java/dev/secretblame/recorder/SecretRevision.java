package dev.secretblame.recorder;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.secretblame.admission.AdmissionReview.UserInfo;
import dev.secretblame.fingerprint.Change;

import java.util.List;
import java.util.Map;

/**
 * Spec of a SecretRevision: metadata and keyed fingerprints, never a value.
 * Field names match deploy/crd.yaml and the Go kubectl plugin.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SecretRevision(
        String secretName,
        String operation,
        UserInfo user,
        String fieldManager,
        String timestamp,
        boolean typeChanged,
        List<Change> changes,
        Map<String, String> fingerprints,
        String keyId,
        String requestUID) {
}
