package dev.secretblame.kube;

import dev.secretblame.recorder.RevisionRecorder;
import dev.secretblame.recorder.RevisionStore;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;

/**
 * Minimal in-cluster client: creates SecretRevisions with the pod's service
 * account. Uses the JDK HttpClient, so there's no Kubernetes client library to
 * pull in or keep up to date.
 */
public final class KubeRevisionStore implements RevisionStore {

    public static final Path SA_DIR = Path.of("/var/run/secrets/kubernetes.io/serviceaccount");

    private final URI baseUri;
    private final Path tokenFile;
    private final HttpClient http;
    private final Function<Object, String> toJson;

    public KubeRevisionStore(URI baseUri, Path tokenFile, HttpClient http, Function<Object, String> toJson) {
        this.baseUri = baseUri;
        this.tokenFile = tokenFile;
        this.http = http;
        this.toJson = toJson;
    }

    /** Builds a store from the standard service-account mount and KUBERNETES_SERVICE_* env. */
    public static KubeRevisionStore inCluster(Function<Object, String> toJson) throws IOException, GeneralSecurityException {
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
        return new KubeRevisionStore(URI.create("https://" + host + ":" + port), SA_DIR.resolve("token"), http, toJson);
    }

    @Override
    public void create(String namespace, Map<String, Object> revisionObject) throws IOException, InterruptedException {
        String path = "/apis/" + RevisionRecorder.GROUP + "/" + RevisionRecorder.VERSION
                + "/namespaces/" + namespace + "/secretrevisions";
        HttpRequest.Builder req = HttpRequest.newBuilder(baseUri.resolve(path))
                .timeout(Duration.ofSeconds(4))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(toJson.apply(revisionObject)));
        if (tokenFile != null) {
            // Re-read on every call: projected tokens are rotated by the kubelet.
            req.header("Authorization", "Bearer " + Files.readString(tokenFile).strip());
        }
        HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 300) {
            String body = resp.body();
            throw new IOException("create " + path + ": HTTP " + resp.statusCode() + ": "
                    + (body.length() > 2048 ? body.substring(0, 2048) : body));
        }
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
