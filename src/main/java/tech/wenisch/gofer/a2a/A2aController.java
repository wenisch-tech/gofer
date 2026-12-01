package tech.wenisch.gofer.a2a;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import tech.wenisch.gofer.config.AgentPrincipal;
import tech.wenisch.gofer.config.AgentTokenAuthenticationFilter;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.service.AgentService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The A2A (agent-to-agent) face of Gofer: an agent card and a JSON-RPC endpoint. */
@RestController
@RequiredArgsConstructor
public class A2aController {

    static final String PROTOCOL_VERSION = "0.3.0";

    private final A2aService a2a;
    private final AgentService agents;

    @GetMapping(value = {"/.well-known/agent-card.json", "/.well-known/agent.json"},
            produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> agentCard(HttpServletRequest request) {
        String base = baseUrl(request);
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("protocolVersion", PROTOCOL_VERSION);
        card.put("name", "Gofer");
        card.put("description", "Hands out binaries (git, java, maven, python, ...) to agents that run without "
                + "internet access. Ask for a tool; if it is not available yet, a human is asked to provide it and "
                + "the task completes with a download link once they approve.");
        card.put("url", base + "/a2a");
        card.put("preferredTransport", "JSONRPC");
        card.put("version", "1.0.0");
        card.put("capabilities", Map.of("streaming", false, "pushNotifications", false,
                "stateTransitionHistory", false));
        card.put("defaultInputModes", List.of("text/plain", "application/json"));
        card.put("defaultOutputModes", List.of("text/plain", "application/json"));
        card.put("securitySchemes", Map.of("bearer", Map.of("type", "http", "scheme", "bearer",
                "description", "Agent token created in the Gofer web UI (gfr_...)")));
        card.put("security", List.of(Map.of("bearer", List.of())));
        card.put("skills", List.of(
                skill("request-binary", "Request a binary",
                        "Ask for a binary by name, optionally with version, os and arch. Completes with download "
                                + "instructions when available; stays 'submitted' while a human decides.",
                        List.of("binary", "package", "download", "tooling"),
                        List.of("I need maven 3.9", "{\"name\":\"jq\",\"reason\":\"parse JSON in CI\"}")),
                skill("search-binaries", "Search the catalog",
                        "List the binaries that can be downloaded right now.",
                        List.of("catalog", "search"),
                        List.of("search java", "list"))));
        return card;
    }

    @PostMapping(value = "/a2a", consumes = MediaType.ALL_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> rpc(@RequestBody(required = false) Map<String, Object> body,
                                   HttpServletRequest request) {
        Object id = body == null ? null : body.get("id");
        if (body == null || !"2.0".equals(body.get("jsonrpc")) || !(body.get("method") instanceof String method)) {
            return error(id, -32600, "Invalid JSON-RPC request");
        }
        Agent agent = currentAgent(request);
        if (agent == null) {
            return error(id, -32600, "Not authenticated as an agent");
        }
        String base = baseUrl(request);
        Map<String, Object> params = body.get("params") instanceof Map<?, ?> p ? castMap(p) : Map.of();

        try {
            return switch (method) {
                case "message/send" -> {
                    A2aService.SendResult result = a2a.send(agent, mapOrNull(params.get("message")), base);
                    yield ok(id, switch (result) {
                        case A2aService.TaskResult t -> t.task();
                        case A2aService.MessageResult m -> m.message();
                    });
                }
                case "tasks/get" -> a2a.get(agent, taskId(params), base)
                        .map(task -> ok(id, task))
                        .orElseGet(() -> error(id, -32001, "Task not found"));
                case "tasks/cancel" -> {
                    String taskId = taskId(params);
                    if (a2a.isFinished(agent, taskId)) {
                        yield error(id, -32002, "Task cannot be canceled");
                    }
                    yield a2a.cancel(agent, taskId, base)
                            .map(task -> ok(id, task))
                            .orElseGet(() -> error(id, -32001, "Task not found"));
                }
                case "message/stream", "tasks/resubscribe" -> error(id, -32004, "Streaming is not supported");
                case "tasks/pushNotificationConfig/set", "tasks/pushNotificationConfig/get" ->
                        error(id, -32003, "Push notifications are not supported");
                case "agent/getAuthenticatedExtendedCard" -> error(id, -32007, "No extended agent card");
                default -> error(id, -32601, "Method not found: " + method);
            };
        } catch (A2aService.InvalidParams e) {
            return error(id, -32602, e.getMessage());
        }
    }

    private Agent currentAgent(HttpServletRequest request) {
        Object principal = request.getAttribute(AgentTokenAuthenticationFilter.ATTRIBUTE);
        return principal instanceof AgentPrincipal p ? agents.find(p.id()).filter(Agent::isEnabled).orElse(null) : null;
    }

    private static String taskId(Map<String, Object> params) {
        Object id = params.get("id");
        if (id == null) {
            throw new A2aService.InvalidParams("params.id is required");
        }
        return String.valueOf(id);
    }

    private static String baseUrl(HttpServletRequest request) {
        return ServletUriComponentsBuilder.fromContextPath(request).build().toUriString();
    }

    private static Map<String, Object> skill(String id, String name, String description, List<String> tags,
                                             List<String> examples) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", id);
        s.put("name", name);
        s.put("description", description);
        s.put("tags", tags);
        s.put("examples", examples);
        return s;
    }

    private static Map<String, Object> ok(Object id, Object result) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("jsonrpc", "2.0");
        r.put("id", id);
        r.put("result", result);
        return r;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("jsonrpc", "2.0");
        r.put("id", id);
        r.put("error", Map.of("code", code, "message", message));
        return r;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private static Map<String, Object> mapOrNull(Object o) {
        return o instanceof Map<?, ?> m ? castMap(m) : null;
    }
}
