package dev.secretblame.kube;

import com.sun.net.httpserver.HttpServer;
import dev.secretblame.recorder.StoredRevision;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KubeRevisionStoreTest {

    record Response(int status, String body) {}

    HttpServer server;
    final List<String> requests = new ArrayList<>();

    @AfterEach
    void stop() {
        server.stop(0);
    }

    /** Fake API server: records "METHOD URI AUTH BODY" and answers via {@code handler}. */
    KubeRevisionStore store(Path token, Function<String, Response> handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String uri = ex.getRequestURI().toString();
            requests.add(ex.getRequestMethod() + " " + uri + " "
                    + ex.getRequestHeaders().getFirst("Authorization") + " "
                    + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Response r = handler.apply(uri);
            byte[] body = r.body().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(r.status(), body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return new KubeRevisionStore(base, token, HttpClient.newHttpClient(), JsonMapper.builder().build());
    }

    @Test
    void createPostsToNamespacedCollectionWithFreshToken() throws Exception {
        Path token = Files.createTempFile("token", "");
        Files.writeString(token, "tok-1\n");
        var store = store(token, uri -> new Response(201, "{}"));

        store.create("shop", Map.of("kind", "SecretRevision"));
        assertThat(requests.getLast()).isEqualTo(
                "POST /apis/secretblame.dev/v1alpha1/namespaces/shop/secretrevisions Bearer tok-1 {\"kind\":\"SecretRevision\"}");

        Files.writeString(token, "tok-2"); // kubelet rotated the token
        store.create("shop", Map.of());
        assertThat(requests.getLast()).contains("Bearer tok-2");
    }

    @Test
    void createFailsOnErrorStatus() throws Exception {
        var store = store(null, uri -> new Response(403, "forbidden"));
        assertThatThrownBy(() -> store.create("shop", Map.of()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("HTTP 403");
    }

    @Test
    void listFollowsContinueTokensAndSkipsForeignObjects() throws Exception {
        var store = store(null, uri -> uri.contains("continue=") ? new Response(200, """
                {"metadata":{},"items":[
                  {"metadata":{"namespace":"shop","name":"db-2"},"spec":{"secretName":"db","timestamp":"2026-12-02T00:00:00Z"}}]}
                """) : new Response(200, """
                {"metadata":{"continue":"a b"},"items":[
                  {"metadata":{"namespace":"shop","name":"db-1"},"spec":{"secretName":"db","timestamp":"2026-12-01T00:00:00Z"}},
                  {"metadata":{"namespace":"shop","name":"junk"},"spec":{}}]}
                """));

        assertThat(store.list()).containsExactly(
                new StoredRevision("shop", "db-1", "db", Instant.parse("2026-12-01T00:00:00Z")),
                new StoredRevision("shop", "db-2", "db", Instant.parse("2026-12-02T00:00:00Z")));
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0)).startsWith("GET /apis/secretblame.dev/v1alpha1/secretrevisions?limit=500 ");
        assertThat(requests.get(1)).contains("&continue=a+b ");
    }

    @Test
    void deleteIgnoresAlreadyDeleted() throws Exception {
        var store = store(null, uri -> new Response(404, "{}"));
        store.delete(new StoredRevision("shop", "db-1", "db", Instant.EPOCH));
        assertThat(requests.getLast()).startsWith("DELETE /apis/secretblame.dev/v1alpha1/namespaces/shop/secretrevisions/db-1 ");
    }
}
