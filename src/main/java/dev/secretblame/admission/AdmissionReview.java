package dev.secretblame.admission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * The few fields of admission.k8s.io/v1 AdmissionReview that we need.
 * {@code object} is null on DELETE, {@code oldObject} is null on CREATE.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdmissionReview(String apiVersion, String kind, Request request, Response response) {

    public static AdmissionReview allow(String uid) {
        return new AdmissionReview("admission.k8s.io/v1", "AdmissionReview", null, new Response(uid, true));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Request(
            String uid,
            String name,
            String namespace,
            String operation,
            UserInfo userInfo,
            Secret object,
            Secret oldObject,
            Boolean dryRun,
            Options options) {

        public boolean isDryRun() {
            return Boolean.TRUE.equals(dryRun);
        }
    }

    public record Response(String uid, boolean allowed) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserInfo(String username, List<String> groups) {}

    /** Subset of core/v1 Secret. Jackson decodes the base64 data into byte[]. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Secret(String type, Map<String, byte[]> data) {

        public Map<String, byte[]> dataOrEmpty() {
            return data == null ? Map.of() : data;
        }
    }

    /** Covers Create/Update/DeleteOptions; only fieldManager matters. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Options(String fieldManager) {}
}
