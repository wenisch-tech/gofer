package tech.wenisch.gofer;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** A stand-in for an OpenAI-compatible server (vLLM, Ollama, LiteLLM...) on a self-signed certificate. */
public final class AiStub implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** What the stub saw, one entry per chat request. */
    public record Call(String authorization, JsonNode body) {
    }

    private final HttpsServer server;
    public final List<Call> calls = new CopyOnWriteArrayList<>();
    /** The assistant message content the stub answers with. */
    public volatile String answer = "{}";

    private AiStub(HttpsServer server) {
        this.server = server;
    }

    public static AiStub start(String keystore) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = AiStub.class.getResourceAsStream("/tls/" + keystore)) {
            store.load(in, "changeit".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, "changeit".toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);

        HttpsServer https = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        https.setHttpsConfigurator(new HttpsConfigurator(context));
        AiStub stub = new AiStub(https);
        https.createContext("/v1/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            stub.calls.add(new Call(exchange.getRequestHeaders().getFirst("Authorization"), JSON.readTree(body)));
            byte[] response = JSON.writeValueAsBytes(Map.of(
                    "id", "stub", "object", "chat.completion", "created", 0, "model", "stub",
                    "choices", List.of(Map.of("index", 0, "finish_reason", "stop",
                            "message", Map.of("role", "assistant", "content", stub.answer))),
                    "usage", Map.of("prompt_tokens", 1, "completion_tokens", 1, "total_tokens", 2)));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        https.start();
        return stub;
    }

    public String baseUrl() {
        return "https://localhost:" + server.getAddress().getPort() + "/v1";
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
