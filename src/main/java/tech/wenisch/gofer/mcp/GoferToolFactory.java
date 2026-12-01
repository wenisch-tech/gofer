package tech.wenisch.gofer.mcp;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tech.wenisch.gofer.config.AgentPrincipal;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.DownloadChannel;
import tech.wenisch.gofer.service.AgentService;
import tech.wenisch.gofer.service.BinaryBroker;
import tech.wenisch.gofer.service.RequestService;
import tech.wenisch.gofer.util.Names;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/** Builds the MCP tool definitions, the fixed ones and the per-binary ones. */
@Component
@RequiredArgsConstructor
public class GoferToolFactory {

    static final String SEARCH = "search_binaries";
    static final String REQUEST = "request_binary";
    static final String CHECK = "check_request";
    static final String GET = "get_binary";
    private static final int MAX_NAME = 64;
    private static final int MAX_DESCRIPTION = 1500;

    private final BinaryBroker broker;
    private final AgentService agents;

    public List<SyncToolSpecification> coreTools() {
        List<SyncToolSpecification> tools = new ArrayList<>();

        tools.add(spec(SEARCH,
                "List the binaries that are available for download, optionally filtered. Call this first to see "
                        + "what exists before asking for something new.",
                schema(Map.of("query", string("Name or keyword, for example 'maven' or 'java'. Leave empty to list everything.")),
                        List.of()),
                (ctx, args) -> ok(broker.search(str(args, "query")))));

        tools.add(spec(REQUEST,
                "Ask for a binary you need but cannot find. If it is already available you get download "
                        + "instructions straight away; otherwise a human is asked to provide it and you receive a "
                        + "requestId to poll with check_request. State why you need it, so the human can decide.",
                schema(requestProperties(true), List.of("name")),
                (ctx, args) -> {
                    Agent agent = agent(ctx);
                    if (agent == null) {
                        return error("Not authenticated as an agent.");
                    }
                    return render(broker.request(agent, new RequestService.Ask(str(args, "name"), str(args, "version"),
                            str(args, "os"), str(args, "arch"), str(args, "reason")), McpContext.baseUrl(ctx),
                            DownloadChannel.MCP));
                }));

        tools.add(spec(CHECK,
                "Check a request made with request_binary. Returns the download instructions once a human "
                        + "approved it, or says it is still pending or was declined.",
                schema(Map.of("requestId", integer("The requestId returned by request_binary.")), List.of("requestId")),
                (ctx, args) -> {
                    Agent agent = agent(ctx);
                    if (agent == null) {
                        return error("Not authenticated as an agent.");
                    }
                    Long id = number(args, "requestId");
                    return render(broker.check(agent, id, McpContext.baseUrl(ctx), DownloadChannel.MCP));
                }));

        tools.add(spec(GET,
                "Get download instructions (a curl command with a time-limited link and a checksum) for an "
                        + "available binary. If it is not available, use request_binary.",
                schema(requestProperties(false), List.of("name")),
                (ctx, args) -> {
                    Agent agent = agent(ctx);
                    if (agent == null) {
                        return error("Not authenticated as an agent.");
                    }
                    return render(broker.get(agent, str(args, "name"), str(args, "version"), str(args, "os"),
                            str(args, "arch"), McpContext.baseUrl(ctx), DownloadChannel.MCP));
                }));
        return tools;
    }

    /** One {@code get_<tool>} tool for all approved files of a tool. */
    public SyncToolSpecification dynamicTool(String toolName, List<Artifact> items) {
        String name = toolId(toolName);
        if (name == null || items.isEmpty()) {
            return null;
        }
        Artifact first = items.get(0);
        Set<String> versions = new LinkedHashSet<>();
        Set<String> platforms = new LinkedHashSet<>();
        Set<String> oses = new LinkedHashSet<>();
        Set<String> arches = new LinkedHashSet<>();
        for (Artifact a : items) {
            if (!a.getVersion().isBlank()) {
                versions.add(a.getVersion());
            }
            platforms.add(a.getOs() + "/" + a.getArch());
            oses.add(a.getOs());
            arches.add(a.getArch());
        }

        StringBuilder d = new StringBuilder("Get download instructions for ");
        d.append(first.getDisplayName() == null || first.getDisplayName().isBlank() ? toolName : first.getDisplayName());
        d.append(". ");
        if (first.getSummary() != null && !first.getSummary().isBlank()) {
            d.append(first.getSummary()).append(' ');
        }
        if (!versions.isEmpty()) {
            d.append("Versions: ").append(String.join(", ", versions)).append(". ");
        }
        d.append("Platforms: ").append(String.join(", ", platforms)).append('.');
        if (!first.getCapabilities().isEmpty()) {
            d.append(" Can: ").append(String.join("; ", first.getCapabilities().stream().limit(6).toList())).append('.');
        }
        if (!first.getRequires().isEmpty()) {
            d.append(" Requires: ").append(String.join(", ", first.getRequires())).append('.');
        }

        Map<String, Object> props = new LinkedHashMap<>();
        props.put("version", string(versions.isEmpty() ? "Version or version prefix. Default: newest."
                : "Version or version prefix; one of: " + String.join(", ", versions) + ". Default: newest."));
        props.put("os", withEnum(string("Operating system. Default: linux."), oses));
        props.put("arch", withEnum(string("CPU architecture. Default: amd64."), arches));

        return spec(name, truncate(d.toString(), MAX_DESCRIPTION), schema(props, List.of()),
                (ctx, args) -> {
                    Agent agent = agent(ctx);
                    if (agent == null) {
                        return error("Not authenticated as an agent.");
                    }
                    return render(broker.get(agent, toolName, str(args, "version"), str(args, "os"),
                            str(args, "arch"), McpContext.baseUrl(ctx), DownloadChannel.MCP));
                });
    }

    /** The MCP tool name for a catalog tool, or null when it would clash with a fixed tool. */
    static String toolId(String toolName) {
        // Hyphens are legal in tool names and keep the name derivable from the catalog entry.
        String safe = Names.normalize(toolName).replaceAll("[^a-z0-9-]+", "_").replaceAll("^[_-]+|[_-]+$", "");
        if (safe.isEmpty()) {
            return null;
        }
        String id = "get_" + safe;
        if (id.length() > MAX_NAME) {
            id = id.substring(0, MAX_NAME);
        }
        return id.equals(GET) ? null : id;
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────────────────────

    private SyncToolSpecification spec(String name, String description, Map<String, Object> inputSchema,
                                       BiFunction<io.modelcontextprotocol.common.McpTransportContext, Map<String, Object>, CallToolResult> handler) {
        McpSchema.Tool tool = McpSchema.Tool.builder().name(name).description(description)
                .inputSchema(inputSchema).build();
        return SyncToolSpecification.builder().tool(tool).callHandler((McpSyncServerExchange exchange, CallToolRequest request) -> {
            try {
                Map<String, Object> args = request.arguments() == null ? Map.of() : request.arguments();
                return handler.apply(exchange.transportContext(), args);
            } catch (RuntimeException e) {
                return error("The request failed: " + e.getMessage());
            }
        }).build();
    }

    private Agent agent(io.modelcontextprotocol.common.McpTransportContext ctx) {
        AgentPrincipal principal = McpContext.agent(ctx);
        return principal == null ? null : agents.find(principal.id()).filter(Agent::isEnabled).orElse(null);
    }

    private static CallToolResult render(BinaryBroker.Reply reply) {
        return CallToolResult.builder().addTextContent(reply.text()).isError(reply.isError()).build();
    }

    private static CallToolResult ok(String text) {
        return CallToolResult.builder().addTextContent(text).isError(false).build();
    }

    private static CallToolResult error(String text) {
        return CallToolResult.builder().addTextContent(text).isError(true).build();
    }

    private static Map<String, Object> requestProperties(boolean withReason) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", string("The tool you need, for example 'maven', 'git', 'python' or 'jq'."));
        props.put("version", string("Version or version prefix, for example '17' or '>=3.8'. Optional."));
        props.put("os", string("Operating system: linux, darwin or windows. Default: linux."));
        props.put("arch", string("CPU architecture: amd64 or arm64. Default: amd64."));
        if (withReason) {
            props.put("reason", string("What you need it for. The human who approves sees this."));
        }
        return props;
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }

    private static Map<String, Object> string(String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "string");
        m.put("description", description);
        return m;
    }

    private static Map<String, Object> integer(String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "integer");
        m.put("description", description);
        return m;
    }

    private static Map<String, Object> withEnum(Map<String, Object> property, Set<String> values) {
        if (values.size() > 1 || !values.contains("any")) {
            property.put("enum", values.stream().collect(Collectors.toCollection(ArrayList::new)));
        }
        return property;
    }

    private static String str(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static Long number(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return v == null ? null : Long.parseLong(String.valueOf(v).trim().replace("#", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
