package tech.wenisch.gofer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.DownloadOutcome;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.repository.BinaryRequestRepository;
import tech.wenisch.gofer.repository.DownloadEventRepository;
import tech.wenisch.gofer.service.RequestService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole point of Gofer, end to end over real HTTP: ask, get told to wait, approve, download. */
class AgentFlowIntegrationTest extends IntegrationTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern LINK = Pattern.compile("'(http[^']+/dl/[^']+)'");

    @Autowired
    RequestService requests;
    @Autowired
    BinaryRequestRepository requestRepository;
    @Autowired
    DownloadEventRepository downloadEvents;

    private final HttpClient http = HttpClient.newHttpClient();

    private String newAgentToken() {
        return agents.create(unique("agent"), "integration test").token();
    }

    private HttpResponse<byte[]> get(String url, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).GET();
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String linkIn(String text) {
        Matcher m = LINK.matcher(text);
        assertThat(m.find()).as("a download link in:\n" + text).isTrue();
        return m.group(1);
    }

    private static long requestIdIn(String text) {
        Matcher m = Pattern.compile("requestId=(\\d+)").matcher(text);
        assertThat(m.find()).as("a request id in:\n" + text).isTrue();
        return Long.parseLong(m.group(1));
    }

    @Test
    void anAgentSeesTheFixedToolsAndNothingElseOnAnEmptyCatalog() throws Exception {
        try (McpClient mcp = new McpClient(base(), newAgentToken()).connect()) {
            assertThat(mcp.toolNames()).contains("search_binaries", "request_binary", "check_request", "get_binary");
            assertThat(mcp.call("search_binaries", Map.of("query", "no-such-tool-" + System.nanoTime())).text())
                    .contains("Nothing matches");
        }
    }

    @Test
    void askWaitApproveDownloadOverMcp() throws Exception {
        String tool = unique("hammer");
        byte[] content = "#!/bin/sh\necho swing\n".getBytes(StandardCharsets.UTF_8);
        String token = newAgentToken();

        try (McpClient mcp = new McpClient(base(), token).connect()) {
            // 1. nothing there yet: the agent is told a human has been asked
            McpClient.ToolResult pending = mcp.call("request_binary",
                    Map.of("name", tool, "reason", "to drive some nails"));
            assertThat(pending.error()).isFalse();
            assertThat(pending.text()).contains("Not available yet").contains(tool);
            long requestId = requestIdIn(pending.text());
            assertThat(requests.pending()).anySatisfy(r -> {
                assertThat(r.getId()).isEqualTo(requestId);
                assertThat(r.getReason()).isEqualTo("to drive some nails");
                assertThat(r.getAgent().getName()).startsWith("agent-");
            });
            assertThat(mcp.call("check_request", Map.of("requestId", requestId)).text()).contains("Not available yet");
            assertThat(mcp.toolNames()).doesNotContain("get_" + tool);

            // 2. an admin uploads and approves it: the tool list changes live
            mcp.drainNotifications();
            Artifact artifact = publish(tool, "1.2.3", content, tool + "-alias");
            assertThat(mcp.awaitNotification("notifications/tools/list_changed", 5))
                    .as("the client is told the tool list changed").isTrue();
            assertThat(mcp.toolNames()).contains("get_" + tool);
            assertThat(mcp.tool("get_" + tool).path("description").asString()).contains("1.2.3").contains("linux/amd64");

            // 3. the waiting request answered itself
            assertThat(requestRepository.findById(requestId)).get()
                    .satisfies(r -> assertThat(r.getStatus()).isEqualTo(RequestStatus.FULFILLED));
            McpClient.ToolResult fulfilled = mcp.call("check_request", Map.of("requestId", requestId));
            assertThat(fulfilled.error()).isFalse();
            assertThat(fulfilled.text()).contains("fulfilled").contains("sha256sum -c").contains(artifact.getSha256());

            // 4. the link in the instructions really downloads the file
            HttpResponse<byte[]> download = get(linkIn(fulfilled.text()), null);
            assertThat(download.statusCode()).isEqualTo(200);
            assertThat(download.body()).isEqualTo(content);
            assertThat(download.headers().firstValue("X-Checksum-SHA256")).contains(artifact.getSha256());

            // 5. the dynamic tool and an alias find it too
            assertThat(mcp.call("get_" + tool, Map.of()).text()).contains(tool).contains("/dl/");
            assertThat(mcp.call("get_binary", Map.of("name", tool + "-alias")).error()).isFalse();
            assertThat(mcp.call("request_binary", Map.of("name", tool)).text()).startsWith("Available now");
        }

        // 6. every download was recorded
        assertThat(downloadEvents.countByArtifactId(catalog.search(tool).get(0).getId())).isGreaterThanOrEqualTo(1);
    }

    @Test
    void downloadLinksRejectTamperingAndAcceptBearerTokens() throws Exception {
        String tool = unique("saw");
        byte[] content = "plank".getBytes(StandardCharsets.UTF_8);
        String token = newAgentToken();
        publish(tool, "2", content);

        try (McpClient mcp = new McpClient(base(), token).connect()) {
            String url = linkIn(mcp.call("get_binary", Map.of("name", tool)).text());
            assertThat(get(url, null).statusCode()).isEqualTo(200);
            assertThat(get(url.replaceAll("sig=.*", "sig=forged"), null).statusCode()).isEqualTo(403);
            assertThat(get(url.replace("&a=", "&a=9"), null).statusCode()).as("another agent id").isEqualTo(403);

            String bare = url.substring(0, url.indexOf('?'));
            assertThat(get(bare, null).statusCode()).isEqualTo(403);
            assertThat(get(bare, token).statusCode()).as("bearer instead of signature").isEqualTo(200);
            assertThat(get(bare, "gfr_wrong").statusCode()).isEqualTo(401);
            assertThat(get(bare.substring(0, bare.lastIndexOf('/') + 1) + "other-name", token).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void aWithdrawnBinaryDisappearsFromTheToolListAndTheDownload() throws Exception {
        String tool = unique("lathe");
        String token = newAgentToken();
        Artifact artifact = publish(tool, "1", "x".getBytes(StandardCharsets.UTF_8));

        try (McpClient mcp = new McpClient(base(), token).connect()) {
            assertThat(mcp.toolNames()).contains("get_" + tool);
            String url = linkIn(mcp.call("get_binary", Map.of("name", tool)).text());

            mcp.drainNotifications();
            catalog.revoke(artifact.getId());

            assertThat(mcp.awaitNotification("notifications/tools/list_changed", 5)).isTrue();
            assertThat(mcp.toolNames()).doesNotContain("get_" + tool);
            assertThat(get(url, null).statusCode()).as("old links stop working").isEqualTo(404);
            assertThat(mcp.call("get_binary", Map.of("name", tool)).error()).isTrue();
        }
    }

    @Test
    void agentsCannotReadEachOthersRequests() throws Exception {
        String tool = unique("secret-tool");
        long requestId;
        try (McpClient first = new McpClient(base(), newAgentToken()).connect()) {
            requestId = requestIdIn(first.call("request_binary", Map.of("name", tool)).text());
        }
        try (McpClient other = new McpClient(base(), newAgentToken()).connect()) {
            McpClient.ToolResult result = other.call("check_request", Map.of("requestId", requestId));
            assertThat(result.error()).isTrue();
            assertThat(result.text()).contains("no request #" + requestId);
        }
    }

    @Test
    void askingAgainBumpsTheSameRequestInsteadOfCreatingAnother() throws Exception {
        String tool = unique("clamp");
        try (McpClient mcp = new McpClient(base(), newAgentToken()).connect()) {
            long first = requestIdIn(mcp.call("request_binary", Map.of("name", tool, "reason", "one")).text());
            long second = requestIdIn(mcp.call("request_binary", Map.of("name", tool.toUpperCase(), "reason", "two")).text());
            assertThat(second).isEqualTo(first);
            assertThat(requestRepository.findById(first)).get().satisfies(r -> {
                assertThat(r.getRequestCount()).isEqualTo(2);
                assertThat(r.getReason()).as("the latest reason wins").isEqualTo("two");
            });
        }
    }

    @Test
    void aDisabledAgentIsLockedOutImmediately() throws Exception {
        var issued = agents.create(unique("agent"), null);
        try (McpClient mcp = new McpClient(base(), issued.token()).connect()) {
            assertThat(mcp.toolNames()).isNotEmpty();
        }
        agents.setEnabled(issued.agent().getId(), false);
        assertThat(new McpClient(base(), issued.token()).post(Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"))
                .statusCode()).isEqualTo(401);
    }

    @Test
    void declinedRequestsTellTheAgentWhyAndNotToAskAgain() throws Exception {
        String tool = unique("forbidden");
        try (McpClient mcp = new McpClient(base(), newAgentToken()).connect()) {
            long id = requestIdIn(mcp.call("request_binary", Map.of("name", tool)).text());
            requests.reject(id, "Use the built-in tooling instead.", "admin");
            McpClient.ToolResult result = mcp.call("check_request", Map.of("requestId", id));
            assertThat(result.error()).isTrue();
            assertThat(result.text()).contains("declined").contains("Use the built-in tooling instead.");
        }
    }

    // ── A2A ─────────────────────────────────────────────────────────────────────────────────────

    private JsonNode rpc(String token, String method, Object params) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + "/a2a"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(
                        Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params)))).build();
        return JSON.readTree(http.send(request, HttpResponse.BodyHandlers.ofString()).body());
    }

    private static Map<String, Object> dataMessage(Map<String, Object> data) {
        return Map.of("message", Map.of("role", "user", "messageId", "m", "parts",
                List.of(Map.of("kind", "data", "data", data))));
    }

    @Test
    void anA2aTaskStaysSubmittedUntilTheCatalogCanAnswerThenCompletes() throws Exception {
        String tool = unique("drill");
        String token = newAgentToken();

        JsonNode sent = rpc(token, "message/send", dataMessage(Map.of("name", tool, "version", "3", "reason", "holes")));
        JsonNode task = sent.path("result");
        assertThat(task.path("kind").asString()).isEqualTo("task");
        assertThat(task.path("status").path("state").asString()).isEqualTo("submitted");
        String taskId = task.path("id").asString();

        JsonNode waiting = rpc(token, "tasks/get", Map.of("id", taskId)).path("result");
        assertThat(waiting.path("status").path("state").asString()).isEqualTo("submitted");

        byte[] content = "drill-bits".getBytes(StandardCharsets.UTF_8);
        publish(tool, "3.1", content);

        JsonNode done = rpc(token, "tasks/get", Map.of("id", taskId)).path("result");
        assertThat(done.path("status").path("state").asString()).isEqualTo("completed");
        JsonNode parts = done.path("artifacts").path(0).path("parts");
        assertThat(parts.path(0).path("kind").asString()).isEqualTo("text");
        assertThat(parts.path(1).path("kind").asString()).isEqualTo("data");
        assertThat(parts.path(1).path("data").path("sha256").asString()).isEqualTo(sha256(content));

        HttpResponse<byte[]> download = get(parts.path(1).path("data").path("url").asString(), null);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(content);
    }

    @Test
    void anA2aRequestForAnAvailableBinaryCompletesImmediately() throws Exception {
        String tool = unique("level");
        String token = newAgentToken();
        publish(tool, "1", "bubble".getBytes(StandardCharsets.UTF_8));

        JsonNode result = rpc(token, "message/send", Map.of("message", Map.of("role", "user", "messageId", "m",
                "parts", List.of(Map.of("kind", "text", "text", "I need " + tool))))).path("result");
        assertThat(result.path("status").path("state").asString()).isEqualTo("completed");
    }

    @Test
    void a2aSupportsSearchCancelAndReportsErrorsAsJsonRpc() throws Exception {
        String tool = unique("vise");
        String token = newAgentToken();
        publish(tool, "1", "grip".getBytes(StandardCharsets.UTF_8));

        JsonNode search = rpc(token, "message/send", Map.of("message", Map.of("role", "user", "messageId", "m",
                "parts", List.of(Map.of("kind", "text", "text", "search " + tool))))).path("result");
        assertThat(search.path("kind").asString()).isEqualTo("message");
        assertThat(search.path("parts").path(0).path("text").asString()).contains(tool);

        JsonNode submitted = rpc(token, "message/send", dataMessage(Map.of("name", unique("ghost")))).path("result");
        String id = submitted.path("id").asString();
        assertThat(rpc(token, "tasks/cancel", Map.of("id", id)).path("result").path("status").path("state").asString())
                .isEqualTo("canceled");
        assertThat(rpc(token, "tasks/cancel", Map.of("id", id)).path("error").path("code").asInt()).isEqualTo(-32002);

        assertThat(rpc(token, "tasks/get", Map.of("id", "nope")).path("error").path("code").asInt()).isEqualTo(-32001);
        assertThat(rpc(token, "no/such/method", Map.of()).path("error").path("code").asInt()).isEqualTo(-32601);
        assertThat(rpc(token, "message/send", Map.of("message", Map.of("parts", List.of()))).path("error").path("code")
                .asInt()).isEqualTo(-32602);
        assertThat(rpc(token, "message/stream", Map.of()).path("error").path("code").asInt()).isEqualTo(-32004);
    }

    @Test
    void anotherAgentsTaskIsNotFound() throws Exception {
        String owner = newAgentToken();
        String id = rpc(owner, "message/send", dataMessage(Map.of("name", unique("mine")))).path("result").path("id").asString();
        assertThat(rpc(newAgentToken(), "tasks/get", Map.of("id", id)).path("error").path("code").asInt()).isEqualTo(-32001);
    }

    @Test
    void completedDownloadsAreCountedPerAgent() throws Exception {
        String tool = unique("rasp");
        var issued = agents.create(unique("agent"), null);
        publish(tool, "1", "file".getBytes(StandardCharsets.UTF_8));
        try (McpClient mcp = new McpClient(base(), issued.token()).connect()) {
            String url = linkIn(mcp.call("get_binary", Map.of("name", tool)).text());
            get(url, null);
            get(url, null);
        }
        Agent agent = issued.agent();
        long completed = downloadEvents.findAll().stream()
                .filter(e -> e.getAgent() != null && e.getAgent().getId().equals(agent.getId()))
                .filter(e -> e.getOutcome() == DownloadOutcome.COMPLETED).count();
        assertThat(completed).isEqualTo(2);
    }

    @Test
    void requestsAnsweredByTheCatalogAreCreditedToTheCatalogAndTheOnesTheAdminPickedToTheAdmin() throws Exception {
        String tool = unique("anvil");
        long picked;
        long other;
        try (McpClient first = new McpClient(base(), newAgentToken()).connect();
             McpClient second = new McpClient(base(), newAgentToken()).connect()) {
            picked = requestIdIn(first.call("request_binary", Map.of("name", tool)).text());
            other = requestIdIn(second.call("request_binary", Map.of("name", tool)).text());
        }
        // what the admin does when uploading with "answer these requests" ticked for one of them
        Artifact a = TestData.artifact(tool, "1", "linux", "amd64");
        a.setId(null);
        a.setStatus(tech.wenisch.gofer.entity.ArtifactStatus.DISCOVERED);
        a.setS3Key("binaries/" + tool + "/1/linux-amd64/" + tool + "-1");
        Artifact saved = catalog.save(a);
        requests.fulfill(picked, saved.getId(), "admin@example.test");
        catalog.approve(saved.getId());

        assertThat(requestRepository.findById(picked)).get().satisfies(r -> {
            assertThat(r.getStatus()).isEqualTo(RequestStatus.FULFILLED);
            assertThat(r.getResolvedBy()).isEqualTo("admin@example.test");
        });
        assertThat(requestRepository.findById(other)).get().satisfies(r -> {
            assertThat(r.getStatus()).as("the catalog answered the other agent by itself").isEqualTo(RequestStatus.FULFILLED);
            assertThat(r.getResolvedBy()).isEqualTo(RequestService.AUTO);
        });
    }
}
