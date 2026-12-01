package tech.wenisch.gofer.event;

/** A pending request was fulfilled, rejected or cancelled. */
public record RequestResolvedEvent(Long requestId) {
}
