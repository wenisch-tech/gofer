package tech.wenisch.gofer.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import tech.wenisch.gofer.config.GoferProperties;
import tech.wenisch.gofer.controller.AdminViews.AgentView;
import tech.wenisch.gofer.controller.AdminViews.ArtifactRef;
import tech.wenisch.gofer.controller.AdminViews.ArtifactView;
import tech.wenisch.gofer.controller.AdminViews.DownloadView;
import tech.wenisch.gofer.controller.AdminViews.IssuedAgent;
import tech.wenisch.gofer.controller.AdminViews.RequestGroup;
import tech.wenisch.gofer.controller.AdminViews.RequestView;
import tech.wenisch.gofer.controller.AdminViews.RequestsResponse;
import tech.wenisch.gofer.controller.AdminViews.Status;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.entity.BinaryRequest;
import tech.wenisch.gofer.entity.DownloadEvent;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.mcp.DynamicToolRegistry;
import tech.wenisch.gofer.repository.BinaryRequestRepository;
import tech.wenisch.gofer.service.AdminEvents;
import tech.wenisch.gofer.service.AgentService;
import tech.wenisch.gofer.service.AiAnalysisService;
import tech.wenisch.gofer.service.ArtifactAnalysisService;
import tech.wenisch.gofer.service.ArtifactUploadService;
import tech.wenisch.gofer.service.BucketScanner;
import tech.wenisch.gofer.service.CatalogService;
import tech.wenisch.gofer.service.RequestService;
import tech.wenisch.gofer.service.S3Storage;
import tech.wenisch.gofer.service.StatisticsService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Everything the admin pages do, as JSON. Requires the ADMIN role (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminApiController {

    private final CatalogService catalog;
    private final RequestService requests;
    private final AgentService agents;
    private final ArtifactUploadService uploads;
    private final ArtifactAnalysisService analysis;
    private final BucketScanner scanner;
    private final StatisticsService statistics;
    private final AdminEvents events;
    private final S3Storage storage;
    private final GoferProperties props;
    private final AiAnalysisService ai;
    private final DynamicToolRegistry tools;
    private final BinaryRequestRepository requestRepository;

    // ── Status ──────────────────────────────────────────────────────────────────────────────────

    @GetMapping("/status")
    public Status status(HttpServletRequest request) {
        String base = baseUrl(request);
        return new Status(storage.isReachable(), storage.bucket(), storage.prefix(), props.getAi().isEnabled(),
                ai.isAvailable(), base, base + "/mcp", base + "/a2a", base + "/.well-known/agent-card.json",
                tools.toolNames(), requests.pendingCount(), props.isInsecureSkipTlsVerify());
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events() {
        return events.subscribe();
    }

    // ── Requests ────────────────────────────────────────────────────────────────────────────────

    @GetMapping("/requests")
    public RequestsResponse requests() {
        Map<String, List<BinaryRequest>> grouped = requests.pending().stream()
                .collect(Collectors.groupingBy(BinaryRequest::getNormalizedName, LinkedHashMap::new, Collectors.toList()));
        List<RequestGroup> groups = new ArrayList<>();
        grouped.forEach((name, list) -> {
            List<ArtifactRef> suggestions = requests.suggestMatches(list.get(0)).stream()
                    .map(ArtifactRef::of).toList();
            groups.add(new RequestGroup(list.get(0).getRequestedName(),
                    list.stream().mapToLong(BinaryRequest::getRequestCount).sum(),
                    list.stream().map(BinaryRequest::getCreatedAt).min(java.util.Comparator.naturalOrder()).orElse(null),
                    list.stream().map(RequestView::of).toList(), suggestions));
        });
        groups.sort(java.util.Comparator.comparing(RequestGroup::asks).reversed());
        return new RequestsResponse(groups, requests.history().stream().map(RequestView::of).toList());
    }

    public record FulfillBody(Long artifactId) {
    }

    public record RejectBody(String note) {
    }

    @PostMapping("/requests/{id}/fulfill")
    public RequestView fulfill(@PathVariable Long id, @RequestBody FulfillBody body, Authentication auth) {
        return RequestView.of(requests.fulfill(id, body.artifactId(), auth.getName()));
    }

    @PostMapping("/requests/{id}/reject")
    public RequestView reject(@PathVariable Long id, @RequestBody(required = false) RejectBody body, Authentication auth) {
        return RequestView.of(requests.reject(id, body == null ? null : body.note(), auth.getName()));
    }

    // ── Catalog ─────────────────────────────────────────────────────────────────────────────────

    @GetMapping("/artifacts")
    public List<ArtifactView> artifacts() {
        Map<Long, Long> counts = statistics.downloadsByArtifact();
        return catalog.all().stream().map(a -> ArtifactView.of(a, counts.getOrDefault(a.getId(), 0L))).toList();
    }

    @PostMapping(value = "/artifacts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ArtifactView upload(@RequestParam MultipartFile file,
                               @RequestParam(required = false) String toolName,
                               @RequestParam(required = false) String displayName,
                               @RequestParam(required = false) String version,
                               @RequestParam(required = false) String os,
                               @RequestParam(required = false) String arch,
                               @RequestParam(defaultValue = "true") boolean approve,
                               @RequestParam(required = false) String fulfill,
                               Authentication auth) throws IOException {
        List<Long> ids = new ArrayList<>();
        if (fulfill != null && !fulfill.isBlank()) {
            for (String part : fulfill.split(",")) {
                if (!part.isBlank()) {
                    ids.add(Long.parseLong(part.trim()));
                }
            }
        }
        Artifact saved = uploads.upload(new ArtifactUploadService.Upload(file, toolName, displayName, version, os,
                arch, approve, ids, auth.getName()));
        return ArtifactView.of(saved, 0);
    }

    @PostMapping("/artifacts/{id}/approve")
    public ArtifactView approve(@PathVariable Long id) {
        return ArtifactView.of(catalog.approve(id), 0);
    }

    @PostMapping("/artifacts/{id}/revoke")
    public ArtifactView revoke(@PathVariable Long id) {
        return ArtifactView.of(catalog.revoke(id), 0);
    }

    @PostMapping("/artifacts/{id}/reanalyze")
    public Map<String, Object> reanalyze(@PathVariable Long id) {
        catalog.setDescriptionLocked(id, false);
        analysis.analyzeAsync(id);
        return Map.of("queued", true);
    }

    @PutMapping("/artifacts/{id}")
    public ArtifactView update(@PathVariable Long id, @RequestBody CatalogService.MetadataUpdate body) {
        return ArtifactView.of(catalog.update(id, body), 0);
    }

    @DeleteMapping("/artifacts/{id}")
    public Map<String, Object> deleteArtifact(@PathVariable Long id) {
        uploads.delete(id);
        return Map.of("deleted", true);
    }

    @PostMapping("/artifacts/scan")
    public BucketScanner.ScanResult scan() {
        return scanner.scan();
    }

    // ── Agents ──────────────────────────────────────────────────────────────────────────────────

    public record AgentBody(String name, String description) {
    }

    public record EnabledBody(boolean enabled) {
    }

    @GetMapping("/agents")
    public List<AgentView> agents() {
        Map<Long, Long> downloads = statistics.downloadsByAgent();
        return agents.list().stream().map(a -> view(a, downloads)).toList();
    }

    @PostMapping("/agents")
    public IssuedAgent createAgent(@RequestBody AgentBody body) {
        AgentService.IssuedToken issued = agents.create(body.name(), body.description());
        return new IssuedAgent(AgentView.of(issued.agent(), 0, 0), issued.token());
    }

    @PostMapping("/agents/{id}/rotate")
    public IssuedAgent rotate(@PathVariable Long id) {
        AgentService.IssuedToken issued = agents.rotate(id);
        return new IssuedAgent(AgentView.of(issued.agent(), 0, 0), issued.token());
    }

    @PostMapping("/agents/{id}/enabled")
    public AgentView setEnabled(@PathVariable Long id, @RequestBody EnabledBody body) {
        return view(agents.setEnabled(id, body.enabled()), statistics.downloadsByAgent());
    }

    @DeleteMapping("/agents/{id}")
    public Map<String, Object> deleteAgent(@PathVariable Long id) {
        agents.delete(id);
        return Map.of("deleted", true);
    }

    private AgentView view(tech.wenisch.gofer.entity.Agent agent, Map<Long, Long> downloads) {
        long open = requestRepository.findAllByAgentOrderByCreatedAtDesc(agent).stream()
                .filter(r -> r.getStatus() == RequestStatus.PENDING).count();
        return AgentView.of(agent, downloads.getOrDefault(agent.getId(), 0L), open);
    }

    // ── Statistics ──────────────────────────────────────────────────────────────────────────────

    @GetMapping("/stats")
    public StatisticsService.Stats stats(@RequestParam(required = false) String range) {
        return statistics.stats(StatisticsService.Range.parse(range));
    }

    @GetMapping("/downloads")
    public Map<String, Object> downloads(@RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "25") int size) {
        List<DownloadView> rows = statistics.recent(page, size).stream().map(AdminApiController::view).toList();
        return Map.of("items", rows, "total", statistics.totalDownloadEvents());
    }

    @GetMapping(value = "/stats/downloads.csv", produces = "text/csv")
    public ResponseEntity<byte[]> csv(@RequestParam(required = false) String range) {
        String body = statistics.csv(StatisticsService.Range.parse(range));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"gofer-downloads.csv\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(body.getBytes(StandardCharsets.UTF_8));
    }

    private static DownloadView view(DownloadEvent e) {
        Artifact a = e.getArtifact();
        return new DownloadView(e.getId(), e.getStartedAt(), e.getAgent() == null ? null : e.getAgent().getName(),
                a.getToolName(), a.getVersion(), a.getOs(), a.getArch(), a.getFileName(), e.getChannel().name(),
                e.getOutcome().name(), e.getBytesSent(), e.getDurationMs(), e.getRemoteAddress());
    }

    private String baseUrl(HttpServletRequest request) {
        String configured = props.getPublicUrl();
        String base = configured != null && !configured.isBlank() ? configured
                : ServletUriComponentsBuilder.fromContextPath(request).build().toUriString();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    static boolean isApproved(Artifact a) {
        return a.getStatus() == ArtifactStatus.APPROVED;
    }
}
