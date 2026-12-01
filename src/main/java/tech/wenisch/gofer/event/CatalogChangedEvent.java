package tech.wenisch.gofer.event;

/** Published after approved artifacts were added, changed or removed. Drives the live MCP tool list. */
public record CatalogChangedEvent(Long artifactId, String reason) {
}
