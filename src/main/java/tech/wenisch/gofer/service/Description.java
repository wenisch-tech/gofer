package tech.wenisch.gofer.service;

import java.util.List;

/** The human- and agent-readable description of one artifact. Also the shape the AI is asked to return. */
public record Description(String displayName, String summary, List<String> capabilities, List<String> aliases,
                          String usage, List<String> requires) {

    public Description {
        capabilities = capabilities == null ? List.of() : capabilities;
        aliases = aliases == null ? List.of() : aliases;
        requires = requires == null ? List.of() : requires;
    }
}
