package tech.wenisch.gofer.event;

/** A request was created, bumped or resolved; the admin UI refreshes through SSE when it sees this. */
public record RequestChangedEvent(Long requestId, String kind) {
}
