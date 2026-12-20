package dev.secretblame.kube;

import dev.secretblame.recorder.RevisionRecorder;
import dev.secretblame.recorder.RevisionStore;
import dev.secretblame.recorder.StoredRevision;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minimal in-cluster client for SecretRevisions, using the pod's service
 * account. Uses the JDK HttpClient, so there's no Kubernetes client library to
 * pull in or keep up to date.
 */
public final class KubeRevisionStore implements RevisionStore {

    public static final Path SA_DIR = Path.of("/var/run/secrets/kubernetes.io/serviceaccount");

    private static final String API = "/apis/" + RevisionRecorder.GROUP + "/" + RevisionRecorder.VERSION;
    private static final int PAGE_SIZE = 500;

    private final URI baseUri;
    private final Path tokenFile;
    private final HttpClient http;
    private final JsonMapper json;

    public KubeRevisionStore(URI baseUri, Path tokenFile, HttpClient http, JsonMapper json) {
        this.baseUri = baseUri;
        this.tokenFile = tokenFile;
        this.http = http;
        this.json = json;
    }

    /** Builds a store from the standard service-account mount and KUBERNETES_SERVICE_* env. */
    public static KubeRevisionStore inCluster(JsonMapper json) throws IOException, GeneralSecurityException {
        String host = System.getenv("KUBERNETES_SERVICE_HOST");
        String port = System.getenv("KUBERNETES_SERVICE_PORT");
        if (host == null || port == null) {
            throw new IllegalStateException("not running in a cluster (KUBERNETES_SERVICE_HOST unset)");
        }
        if (host.contains(":")) {
            host = "[" + host + "]"; // IPv6
        }
        HttpClient http = HttpClient.newBuilder()
                .sslContext(sslContextFor(SA_DIR.resolve("ca.crt")))
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        return new KubeRevisionStore(URI.create("https://" + host + ":" + port), SA_DIR.resolve("token"), http, json);
    }

    @Override
    public void create(String namespace, Map<String, Object> revisionObject) throws IOException, InterruptedException {
        String path = API + "/namespaces/" + namespace + "/secretrevisions";
        send("POST", path, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(revisionObject)), false);
    }

    @Override
    public List<StoredRevision> list() throws IOException, InterruptedException {
        List<StoredRevision> out = new ArrayList<>();
        String cont = "";
        do {
            String path = API + "/secretrevisions?limit=" + PAGE_SIZE
                    + (cont.isEmpty() ? "" : "&continue=" + URLEncoder.encode(cont, StandardCharsets.UTF_8));
            JsonNode page = json.readTree(send("GET", path, HttpRequest.BodyPublishers.noBody(), false));
            for (JsonNode item : page.path("items")) {
                toStored(item).ifPresent(out::add);
            }
            cont = page.path("metadata").path("continue").asString("");
        } while (!cont.isEmpty());
        return out;
    }

    @Override
    public void delete(StoredRevision revision) throws IOException, InterruptedException {
        String path = API + "/namespaces/" + revision.namespace() + "/secretrevisions/" + revision.name();
        send("DELETE", path, HttpRequest.BodyPublishers.noBody(), true);
    }

    private static Optional<StoredRevision> toStored(JsonNode item) {
        JsonNode meta = item.path("metadata");
        JsonNode spec = item.path("spec");
        try {
            return Optional.of(new StoredRevision(
                    meta.path("namespace").asString(),
                    meta.path("name").asString(),
                    spec.path("secretName").asString(),
                    Instant.parse(spec.path("timestamp").asString())));
        } catch (DateTimeParseException e) {
            return Optional.empty(); // not written by us; leave it alone
        }
    }

    private String send(String method, String path, HttpRequest.BodyPublisher body, boolean notFoundOk)
            throws IOException, InterruptedException {
        HttpRequest.Builder req = HttpRequest.newBuilder(baseUri.resolve(path))
                .timeout(Duration.ofSeconds(4))
                .header("Content-Type", "application/json")
                .method(method, body);
        if (tokenFile != null) {
            // Re-read on every call: projected tokens are rotated by the kubelet.
            req.header("Authorization", "Bearer " + Files.readString(tokenFile).strip());
        }
        HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 300 && !(notFoundOk && resp.statusCode() == 404)) {
            String text = resp.body();
            throw new IOException(method + " " + path + ": HTTP " + resp.statusCode() + ": "
                    + (text.length() > 2048 ? text.substring(0, 2048) : text));
        }
        return resp.body();
    }

    static SSLContext sslContextFor(Path caFile) throws IOException, GeneralSecurityException {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        try (InputStream in = Files.newInputStream(caFile)) {
            int i = 0;
            for (Certificate cert : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                trust.setCertificateEntry("kube-ca-" + i++, cert);
            }
            if (i == 0) {
                throw new GeneralSecurityException("no certificates in " + caFile);
            }
        }
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tmf.getTrustManagers(), null);
        return ctx;
    }
}
