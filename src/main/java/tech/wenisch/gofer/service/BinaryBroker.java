package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.BinaryRequest;
import tech.wenisch.gofer.entity.DownloadChannel;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.util.Names;

import java.util.List;
import java.util.stream.Collectors;

/**
 * The one place that answers "can I have this binary?", shared by the MCP tools and the A2A
 * endpoint so both behave the same.
 */
@Service
@RequiredArgsConstructor
public class BinaryBroker {

    private final CatalogService catalog;
    private final RequestService requests;
    private final DownloadService downloads;

    public enum State { AVAILABLE, PENDING, NOT_FOUND, REJECTED, CANCELLED, ERROR }

    /** What happened, in words an agent can act on, plus the structured parts when there are any. */
    public record Reply(State state, String text, DownloadInstructions instructions, Long requestId) {
        public boolean isError() {
            return state == State.ERROR || state == State.NOT_FOUND || state == State.REJECTED;
        }
    }

    public Reply request(Agent agent, RequestService.Ask ask, String baseUrl, DownloadChannel channel) {
        RequestService.Outcome outcome;
        try {
            outcome = requests.request(agent, ask);
        } catch (IllegalArgumentException e) {
            return new Reply(State.ERROR, e.getMessage(), null, null);
        }
        if (outcome.available()) {
            DownloadInstructions in = downloads.instructions(outcome.artifact(), agent, channel,
                    outcome.request().getId(), baseUrl);
            return new Reply(State.AVAILABLE, "Available now.\n\n" + in.toText(), in, outcome.request().getId());
        }
        BinaryRequest r = outcome.request();
        return new Reply(State.PENDING, pendingText(r), null, r.getId());
    }

    public Reply check(Agent agent, Long requestId, String baseUrl, DownloadChannel channel) {
        BinaryRequest request = requestId == null ? null : requests.find(requestId).orElse(null);
        if (request == null || !request.getAgent().getId().equals(agent.getId())) {
            return new Reply(State.ERROR, "There is no request #" + requestId + " for this agent.", null, requestId);
        }
        return replyFor(request, agent, baseUrl, channel);
    }

    /** The current answer for a request, used by check and by A2A task polling. */
    public Reply replyFor(BinaryRequest request, Agent agent, String baseUrl, DownloadChannel channel) {
        return switch (request.getStatus()) {
            case PENDING -> new Reply(State.PENDING, pendingText(request), null, request.getId());
            case REJECTED -> new Reply(State.REJECTED, "Request #" + request.getId() + " for '"
                    + request.getRequestedName() + "' was declined"
                    + (request.getAdminNote() == null || request.getAdminNote().isBlank() ? "."
                    : ": " + request.getAdminNote())
                    + "\nDo not ask again unless the situation changed; look for another way.", null, request.getId());
            case CANCELLED -> new Reply(State.CANCELLED, "Request #" + request.getId() + " was cancelled.", null,
                    request.getId());
            case FULFILLED -> fulfilled(request, agent, baseUrl, channel);
        };
    }

    private Reply fulfilled(BinaryRequest request, Agent agent, String baseUrl, DownloadChannel channel) {
        Artifact artifact = request.getArtifact();
        if (artifact == null || !isServable(artifact)) {
            CatalogService.Resolution again = catalog.resolve(request.getNormalizedName(),
                    request.getVersionConstraint(), request.getOs(), request.getArch());
            artifact = again.best();
        }
        if (artifact == null) {
            return new Reply(State.NOT_FOUND, "Request #" + request.getId() + " was fulfilled, but the binary is no "
                    + "longer available. Call request_binary again.", null, request.getId());
        }
        DownloadInstructions in = downloads.instructions(artifact, agent, channel, request.getId(), baseUrl);
        return new Reply(State.AVAILABLE, "Request #" + request.getId() + " was fulfilled.\n\n" + in.toText(), in,
                request.getId());
    }

    private boolean isServable(Artifact artifact) {
        return catalog.find(artifact.getId()).map(Artifact::isServable).orElse(false);
    }

    public Reply get(Agent agent, String name, String version, String os, String arch, String baseUrl,
                     DownloadChannel channel) {
        CatalogService.Resolution r = catalog.resolve(name, version, os, arch);
        if (r.best() != null) {
            return new Reply(State.AVAILABLE, downloads.instructions(r.best(), agent, channel, null, baseUrl).toText(),
                    downloads.instructions(r.best(), agent, channel, null, baseUrl), null);
        }
        String similar = catalog.search(name).stream().map(Artifact::getToolName).distinct().limit(5)
                .collect(Collectors.joining(", "));
        return new Reply(State.NOT_FOUND, "'" + name + "' is not available"
                + (version == null || version.isBlank() ? "" : " in version " + version)
                + (similar.isEmpty() ? "." : ". Similar: " + similar + ".")
                + "\nCall request_binary to ask a human to provide it.", null, null);
    }

    public java.util.Optional<BinaryRequest> requestOf(Long id) {
        return requests.find(id);
    }

    public void cancel(Long requestId, Agent agent) {
        requests.cancel(requestId, agent);
    }

    /** A readable listing of the catalog entries matching the query, grouped by tool. */
    public String search(String query) {
        List<Artifact> found = catalog.search(query);
        if (found.isEmpty()) {
            return query == null || query.isBlank()
                    ? "The catalog is empty. Use request_binary to ask for what you need."
                    : "Nothing matches '" + query + "'. Use request_binary to ask for it.";
        }
        StringBuilder sb = new StringBuilder();
        found.stream().collect(Collectors.groupingBy(Artifact::getToolName, java.util.LinkedHashMap::new,
                Collectors.toList())).forEach((tool, items) -> {
            Artifact first = items.get(0);
            sb.append("- ").append(tool);
            if (first.getDisplayName() != null && !first.getDisplayName().isBlank()) {
                sb.append(" (").append(first.getDisplayName()).append(')');
            }
            sb.append(": versions ").append(items.stream().map(a -> a.getVersion().isBlank() ? "-" : a.getVersion())
                    .distinct().collect(Collectors.joining(", ")));
            sb.append("; platforms ").append(items.stream().map(a -> a.getOs() + "/" + a.getArch())
                    .distinct().collect(Collectors.joining(", ")));
            if (first.getSummary() != null && !first.getSummary().isBlank()) {
                sb.append("\n    ").append(first.getSummary());
            }
            if (!first.getAliases().isEmpty()) {
                sb.append("\n    also known as: ").append(String.join(", ", first.getAliases()));
            }
            sb.append('\n');
        });
        return sb.toString();
    }

    private static String pendingText(BinaryRequest r) {
        StringBuilder sb = new StringBuilder("Not available yet. A human has been asked to provide '")
                .append(r.getRequestedName()).append("' (request #").append(r.getId());
        if (r.getRequestCount() > 1) {
            sb.append(", asked ").append(r.getRequestCount()).append(" times");
        }
        sb.append(").\nThis can take a while. Continue with other work and call check_request with requestId=")
                .append(r.getId()).append(" later.");
        return sb.toString();
    }

    static boolean sameName(String a, String b) {
        return Names.normalize(a).equals(Names.normalize(b));
    }
}
