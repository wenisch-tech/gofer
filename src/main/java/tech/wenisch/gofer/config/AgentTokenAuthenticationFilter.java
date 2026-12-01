package tech.wenisch.gofer.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.service.AgentService;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Recognises an agent by its {@code Authorization: Bearer gfr_...} token. A request without a token
 * passes through untouched (the endpoint rules decide whether that is acceptable); a request with a
 * wrong token is rejected right here.
 */
public class AgentTokenAuthenticationFilter extends OncePerRequestFilter {

    /** Request attribute holding the {@link AgentPrincipal}; read by the MCP context extractor. */
    public static final String ATTRIBUTE = "gofer.agent";

    private final AgentService agents;

    public AgentTokenAuthenticationFilter(AgentService agents) {
        this.agents = agents;
    }

    /**
     * MCP answers are streamed, which makes the container dispatch the request a second time to finish
     * it, and Spring Security authorizes that dispatch again. Without a token on it the stream would
     * be cut off with "access denied" half way through the response.
     */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            chain.doFilter(request, response);
            return;
        }
        Optional<Agent> agent = agents.authenticate(header.substring(7).trim());
        if (agent.isEmpty()) {
            unauthorized(response, "Unknown or disabled agent token");
            return;
        }
        AgentPrincipal principal = new AgentPrincipal(agent.get().getId(), agent.get().getName());
        request.setAttribute(ATTRIBUTE, principal);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        chain.doFilter(request, response);
    }

    static void unauthorized(HttpServletResponse response, String message) throws IOException {
        if (response.isCommitted()) {
            return; // an event stream that is already open (the agent was disabled meanwhile) just ends
        }
        try {
            writeUnauthorized(response, message);
        } catch (IllegalStateException e) {
            // The container already gave up on this response, for example after the client left.
        }
    }

    private static void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader("WWW-Authenticate", "Bearer realm=\"gofer\"");
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"unauthorized\",\"message\":\"" + message + "\"}");
    }
}
