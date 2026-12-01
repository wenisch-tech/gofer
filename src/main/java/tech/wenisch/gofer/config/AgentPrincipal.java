package tech.wenisch.gofer.config;

import java.io.Serializable;

/** Who is calling on the agent endpoints: set by {@link AgentTokenAuthenticationFilter}. */
public record AgentPrincipal(Long id, String name) implements Serializable {
}
