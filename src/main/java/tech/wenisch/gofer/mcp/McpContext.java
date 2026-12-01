package tech.wenisch.gofer.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import tech.wenisch.gofer.config.AgentPrincipal;

/** Keys of the values the transport copies from the HTTP request into the MCP call context. */
public final class McpContext {

    public static final String AGENT = "gofer.agent";
    public static final String BASE_URL = "gofer.baseUrl";

    private McpContext() {
    }

    public static AgentPrincipal agent(McpTransportContext context) {
        return context == null ? null : context.get(AGENT) instanceof AgentPrincipal p ? p : null;
    }

    public static String baseUrl(McpTransportContext context) {
        return context == null ? "" : context.get(BASE_URL) instanceof String s ? s : "";
    }
}
