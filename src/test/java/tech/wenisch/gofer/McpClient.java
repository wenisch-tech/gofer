package tech.wenisch.gofer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A minimal MCP client over Streamable HTTP, enough to drive the server the way Claude Code would. */
public final class McpClient implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http = HttpClient.newHttpClient();
    private final String endpoint;
    private final String token;
    private String sessionId;
    private int nextId = 1;
    private final BlockingQueue<String> notifications = new LinkedBlockingQueue<>();
    private java.util.concurrent.CompletableFuture<?> stream;

    public McpClient(String baseUrl, String token) {
        this.endpoint = baseUrl + "/mcp";
        this.token = token;
    }

    /** Initialises the session and opens the server-to-client stream, like a real client. */
    public McpClient connect() throws Exception {
        HttpResponse<String> init = post(Map.of("jsonrpc", "2.0", "id", nextId++, "method", "initialize",
                "params", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                        "clientInfo", Map.of("name", "it", "version", "1"))));
        if (init.statusCode() != 200) {
            throw new IllegalStateException("initialize failed: " + init.statusCode() + " " + init.body());
        }
        sessionId = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
        post(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));

        stream = http.sendAsync(HttpRequest.newBuilder(URI.create(endpoint))
                        .header("Authorization", "Bearer " + token)
                        .header("Accept", "text/event-stream")
                        .header("Mcp-Session-Id", sessionId).GET().build(),
                HttpResponse.BodyHandlers.ofLines()).thenAccept(r -> r.body().forEach(line -> {
            if (line.startsWith("data:")) {
                notifications.add(line.substring(5).trim());
            }
        }));
        Thread.sleep(200); // let the stream attach before the test changes anything
        return this;
    }

    public HttpResponse<String> post(Object body) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(endpoint))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (sessionId != null) {
            request.header("Mcp-Session-Id", sessionId);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** The JSON-RPC response to a request; the server may answer as plain JSON or as an event stream. */
    public JsonNode request(String method, Object params) throws Exception {
        HttpResponse<String> response = post(Map.of("jsonrpc", "2.0", "id", nextId++, "method", method,
                "params", params == null ? Map.of() : params));
        String body = response.body();
        for (String line : body.split("\n")) {
            String candidate = line.startsWith("data:") ? line.substring(5).trim() : line.trim();
            if (candidate.startsWith("{")) {
                return JSON.readTree(candidate);
            }
        }
        throw new IllegalStateException("No JSON in response (" + response.statusCode() + "): " + body);
    }

    public List<String> toolNames() throws Exception {
        JsonNode tools = request("tools/list", null).path("result").path("tools");
        return tools.valueStream().map(t -> t.path("name").asString()).toList();
    }

    public JsonNode tool(String name) throws Exception {
        return request("tools/list", null).path("result").path("tools").valueStream()
                .filter(t -> t.path("name").asString().equals(name)).findFirst().orElse(null);
    }

    /** The text a tool call returned, and whether it was flagged as an error. */
    public record ToolResult(String text, boolean error) {
    }

    public ToolResult call(String tool, Map<String, Object> arguments) throws Exception {
        JsonNode result = request("tools/call", Map.of("name", tool, "arguments", arguments)).path("result");
        return new ToolResult(result.path("content").path(0).path("text").asString(), result.path("isError").asBoolean(false));
    }

    /** Waits for a server notification with this method name. */
    public boolean awaitNotification(String method, long seconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            String message = notifications.poll(200, TimeUnit.MILLISECONDS);
            if (message != null && message.contains(method)) {
                return true;
            }
        }
        return false;
    }

    public void drainNotifications() {
        notifications.clear();
    }

    @Override
    public void close() {
        if (stream != null) {
            stream.cancel(true);
        }
        http.shutdownNow();
    }
}
