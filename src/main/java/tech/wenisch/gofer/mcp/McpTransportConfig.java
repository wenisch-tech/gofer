package tech.wenisch.gofer.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import tech.wenisch.gofer.config.AgentTokenAuthenticationFilter;
import tech.wenisch.gofer.config.GoferProperties;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class McpTransportConfig {

    /**
     * Carries the authenticated agent and the public origin from the HTTP request into the tool
     * handlers, which only see the MCP exchange.
     */
    @Bean
    public McpServerCustomizer<WebMvcStreamableServerTransportProvider.Builder> goferContextExtractor(
            GoferProperties props) {
        return builder -> builder
                .sessionIdleTimeout(props.getMcp().getSessionIdleTimeout())
                .maxSessions(props.getMcp().getMaxSessions())
                .contextExtractor(request -> {
            HttpServletRequest servlet = request.servletRequest();
            Map<String, Object> values = new HashMap<>();
            Object agent = servlet.getAttribute(AgentTokenAuthenticationFilter.ATTRIBUTE);
            if (agent != null) {
                values.put(McpContext.AGENT, agent);
            }
            values.put(McpContext.BASE_URL, ServletUriComponentsBuilder.fromContextPath(servlet).build().toUriString());
            return McpTransportContext.create(values);
        });
    }
}
