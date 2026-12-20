package dev.secretblame.kube;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KubeRevisionStoreTest {

    HttpServer server;

    @AfterEach
    void stop() {
        server.stop(0);
    }

    KubeRevisionStore storeAnswering(int status, AtomicReference<String> seen, Path token) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            seen.set(ex.getRequestMethod() + " " + ex.getRequestURI() + " "
                    + ex.getRequestHeaders().getFirst("Authorization") + " "
                    + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return new KubeRevisionStore(base, token, HttpClient.newHttpClient(), Object::toString);
    }

    @Test
    void postsToNamespacedCollectionWithFreshToken() throws Exception {
        Path token = Files.createTempFile("token", "");
        Files.writeString(token, "tok-1\n");
        var seen = new AtomicReference<String>();
        var store = storeAnswering(201, seen, token);

        store.create("shop", Map.of("kind", "SecretRevision"));
        assertThat(seen.get()).isEqualTo(
                "POST /apis/secretblame.dev/v1alpha1/namespaces/shop/secretrevisions Bearer tok-1 {kind=SecretRevision}");

        Files.writeString(token, "tok-2"); // kubelet rotated the token
        store.create("shop", Map.of());
        assertThat(seen.get()).contains("Bearer tok-2");
    }

    @Test
    void failsOnErrorStatus() throws Exception {
        var store = storeAnswering(403, new AtomicReference<>(), null);
        assertThatThrownBy(() -> store.create("shop", Map.of()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("HTTP 403");
    }
}
