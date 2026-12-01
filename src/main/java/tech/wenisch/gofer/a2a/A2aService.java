package tech.wenisch.gofer.a2a;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tech.wenisch.gofer.entity.A2aTask;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.DownloadChannel;
import tech.wenisch.gofer.repository.A2aTaskRepository;
import tech.wenisch.gofer.service.BinaryBroker;
import tech.wenisch.gofer.service.DownloadInstructions;
import tech.wenisch.gofer.service.RequestService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maps A2A messages and tasks onto the binary broker. A request for a binary that needs a human
 * becomes a task that stays {@code submitted} until an admin answers, which is exactly what the
 * task lifecycle is for.
 */
@Service
@RequiredArgsConstructor
public class A2aService {

    private static final Pattern LEADING_FILLER = Pattern.compile(
            "(?i)^\\s*(please\\s+)?(can\\s+you\\s+)?(i\\s+need|i\\s+want|i'd\\s+like|get\\s+me|give\\s+me|provide|request|fetch|download|get)\\s+(an?\\s+|the\\s+)?");
    private static final Pattern VERSION_TOKEN = Pattern.compile("^[vV]?[<>=~^]*\\d[\\w.+-]*$");

    private final BinaryBroker broker;
    private final A2aTaskRepository tasks;

    /** What a message asks for, taken from a data part or guessed from text. */
    record Intent(String action, String name, String version, String os, String arch, String reason, String query) {
    }

    /** The outcome of {@code message/send}: a task for a binary request, a plain message for a search. */
    sealed interface SendResult permits TaskResult, MessageResult {
    }

    record TaskResult(Map<String, Object> task) implements SendResult {
    }

    record MessageResult(Map<String, Object> message) implements SendResult {
    }

    @Transactional
    public SendResult send(Agent agent, Map<String, Object> message, String baseUrl) {
        if (message == null) {
            throw new InvalidParams("params.message is required");
        }
        Intent intent = intentOf(message);
        if ("search".equals(intent.action())) {
            String text = broker.search(intent.query());
            return new MessageResult(agentMessage(text, null, message));
        }
        if (intent.name() == null || intent.name().isBlank()) {
            throw new InvalidParams("Say which binary you need, e.g. \"maven\" or {\"name\":\"maven\",\"version\":\"3.9\"}");
        }

        BinaryBroker.Reply reply = broker.request(agent, new RequestService.Ask(intent.name(), intent.version(),
                intent.os(), intent.arch(), intent.reason()), baseUrl, DownloadChannel.A2A);
        if (reply.state() == BinaryBroker.State.ERROR) {
            throw new InvalidParams(reply.text());
        }

        A2aTask task = new A2aTask();
        task.setId(UUID.randomUUID().toString());
        Object context = message.get("contextId");
        task.setContextId(context instanceof String s && !s.isBlank() ? s : UUID.randomUUID().toString());
        task.setAgent(agent);
        task.setCreatedAt(Instant.now());
        if (reply.requestId() != null) {
            task.setRequest(broker.requestOf(reply.requestId()).orElse(null));
        }
        tasks.save(task);
        return new TaskResult(taskView(task, agent, baseUrl));
    }

    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> get(Agent agent, String taskId, String baseUrl) {
        return tasks.findById(taskId).filter(t -> t.getAgent().getId().equals(agent.getId()))
                .map(t -> taskView(t, agent, baseUrl));
    }

    @Transactional
    public Optional<Map<String, Object>> cancel(Agent agent, String taskId, String baseUrl) {
        Optional<A2aTask> found = tasks.findById(taskId).filter(t -> t.getAgent().getId().equals(agent.getId()));
        found.ifPresent(t -> {
            if (t.getRequest() != null) {
                broker.cancel(t.getRequest().getId(), agent);
            }
        });
        return found.map(t -> taskView(t, agent, baseUrl));
    }

    /** Whether cancelling still makes sense for this task. */
    @Transactional(readOnly = true)
    public boolean isFinished(Agent agent, String taskId) {
        return tasks.findById(taskId)
                .map(t -> t.getRequest() != null && t.getRequest().getStatus() != tech.wenisch.gofer.entity.RequestStatus.PENDING)
                .orElse(false);
    }

    // ── Task view ───────────────────────────────────────────────────────────────────────────────

    Map<String, Object> taskView(A2aTask task, Agent agent, String baseUrl) {
        BinaryBroker.Reply reply = task.getRequest() == null
                ? new BinaryBroker.Reply(BinaryBroker.State.ERROR, "The request behind this task is gone.", null, null)
                : broker.replyFor(task.getRequest(), agent, baseUrl, DownloadChannel.A2A);

        String state = switch (reply.state()) {
            case AVAILABLE -> "completed";
            case PENDING -> "submitted";
            case REJECTED -> "rejected";
            case CANCELLED -> "canceled";
            case NOT_FOUND, ERROR -> "failed";
        };

        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", state);
        status.put("timestamp", Instant.now().toString());
        status.put("message", agentMessage(reply.text(), task, null));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("kind", "task");
        result.put("id", task.getId());
        result.put("contextId", task.getContextId());
        result.put("status", status);
        if (reply.instructions() != null) {
            result.put("artifacts", List.of(artifactView(reply.instructions())));
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (task.getRequest() != null) {
            metadata.put("requestId", task.getRequest().getId());
        }
        result.put("metadata", metadata);
        return result;
    }

    private static Map<String, Object> artifactView(DownloadInstructions in) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tool", in.toolName());
        data.put("version", in.version());
        data.put("os", in.os());
        data.put("arch", in.arch());
        data.put("fileName", in.fileName());
        data.put("sizeBytes", in.sizeBytes());
        data.put("sha256", in.sha256());
        data.put("url", in.url());
        data.put("expiresAt", in.expiresAt().toString());
        data.put("curl", in.curl());
        data.put("usage", in.usage());
        data.put("requires", in.requires());

        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("artifactId", "binary-" + in.artifactId());
        artifact.put("name", in.toolName() + (in.version() == null || in.version().isBlank() ? "" : " " + in.version()));
        artifact.put("description", "Download instructions for " + in.fileName());
        artifact.put("parts", List.of(textPart(in.toText()), dataPart(data)));
        return artifact;
    }

    static Map<String, Object> agentMessage(String text, A2aTask task, Map<String, Object> inReplyTo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "message");
        m.put("role", "agent");
        m.put("messageId", UUID.randomUUID().toString());
        m.put("parts", List.of(textPart(text)));
        if (task != null) {
            m.put("taskId", task.getId());
            m.put("contextId", task.getContextId());
        } else if (inReplyTo != null && inReplyTo.get("contextId") != null) {
            m.put("contextId", inReplyTo.get("contextId"));
        }
        return m;
    }

    private static Map<String, Object> textPart(String text) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("kind", "text");
        p.put("text", text);
        return p;
    }

    private static Map<String, Object> dataPart(Map<String, Object> data) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("kind", "data");
        p.put("data", data);
        return p;
    }

    // ── Reading a message ───────────────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    static Intent intentOf(Map<String, Object> message) {
        Object rawParts = message.get("parts");
        String text = null;
        Map<String, Object> data = null;
        if (rawParts instanceof List<?> parts) {
            for (Object part : parts) {
                if (!(part instanceof Map<?, ?> map)) {
                    continue;
                }
                Object kind = map.get("kind");
                if ("data".equals(kind) && map.get("data") instanceof Map<?, ?> d && data == null) {
                    data = (Map<String, Object>) d;
                } else if ("text".equals(kind) && map.get("text") instanceof String t && text == null) {
                    text = t;
                }
            }
        }
        if (data != null) {
            String action = string(data.get("action"));
            if ("search".equalsIgnoreCase(action)) {
                return new Intent("search", null, null, null, null, null, string(data.get("query")));
            }
            String name = firstNonBlank(string(data.get("name")), string(data.get("tool")), string(data.get("binary")));
            return new Intent("request", name, string(data.get("version")), string(data.get("os")),
                    string(data.get("arch")), firstNonBlank(string(data.get("reason")), text), null);
        }
        return fromText(text);
    }

    /** Without structured data: "search java", or "I need maven 3.9 for linux" as best we can. */
    static Intent fromText(String text) {
        if (text == null || text.isBlank()) {
            return new Intent("request", null, null, null, null, null, null);
        }
        String trimmed = text.strip();
        if (trimmed.regionMatches(true, 0, "search", 0, 6)) {
            return new Intent("search", null, null, null, null, null, trimmed.substring(6).strip());
        }
        if (trimmed.regionMatches(true, 0, "list", 0, 4)) {
            return new Intent("search", null, null, null, null, null, "");
        }
        Matcher filler = LEADING_FILLER.matcher(trimmed);
        String rest = filler.find() ? trimmed.substring(filler.end()) : trimmed;
        String[] words = rest.split("\\s+");
        List<String> remaining = new ArrayList<>(List.of(words));
        String name = remaining.isEmpty() ? null : remaining.remove(0).replaceAll("[,.;:!?]+$", "");
        String version = null;
        String os = null;
        String arch = null;
        for (String w : remaining) {
            String word = w.replaceAll("[,.;:!?]+$", "");
            String lower = word.toLowerCase();
            if (version == null && VERSION_TOKEN.matcher(word).matches()) {
                version = word;
            } else if (lower.equals("linux") || lower.equals("windows") || lower.equals("darwin") || lower.equals("macos")) {
                os = lower;
            } else if (lower.equals("amd64") || lower.equals("arm64") || lower.equals("x86_64") || lower.equals("aarch64")) {
                arch = lower;
            }
        }
        return new Intent("request", name, version, os, arch, trimmed, null);
    }

    private static String string(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    /** A bad parameter: becomes a JSON-RPC -32602 error. */
    static class InvalidParams extends RuntimeException {
        InvalidParams(String message) {
            super(message);
        }
    }
}
