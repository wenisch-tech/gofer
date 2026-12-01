package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.BinaryRequest;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.event.RequestChangedEvent;
import tech.wenisch.gofer.event.RequestResolvedEvent;
import tech.wenisch.gofer.repository.BinaryRequestRepository;
import tech.wenisch.gofer.util.Names;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** What agents ask for, and how an admin answers. */
@Slf4j
@Service
@RequiredArgsConstructor
public class RequestService {

    public static final String AUTO = "auto";

    private final BinaryRequestRepository requests;
    private final CatalogService catalog;
    private final ApplicationEventPublisher events;

    public record Ask(String name, String version, String os, String arch, String reason) {
    }

    /** Either the artifact to hand out right away, or the pending request that now waits for an admin. */
    public record Outcome(Artifact artifact, BinaryRequest request) {
        public boolean available() {
            return artifact != null;
        }
    }

    @Transactional
    public Outcome request(Agent agent, Ask ask) {
        String normalized = Names.normalize(ask.name());
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Say which binary you need, for example 'maven' or 'git'");
        }
        String os = Names.normalizeOs(ask.os());
        String arch = Names.normalizeArch(ask.arch());
        String version = Names.clean(ask.version(), 100);
        String reason = Names.clean(ask.reason(), 2000);

        CatalogService.Resolution resolution = catalog.resolve(normalized, version, os, arch);
        if (resolution.best() != null) {
            BinaryRequest done = newRequest(agent, ask, normalized, os, arch, version, reason);
            done.setStatus(RequestStatus.FULFILLED);
            done.setArtifact(resolution.best());
            done.setResolvedAt(Instant.now());
            done.setResolvedBy(AUTO);
            requests.save(done);
            events.publishEvent(new RequestChangedEvent(done.getId(), "answered"));
            return new Outcome(resolution.best(), done);
        }

        Optional<BinaryRequest> open = requests.findFirstByAgentAndNormalizedNameAndOsAndArchAndStatus(
                agent, normalized, os, arch, RequestStatus.PENDING);
        BinaryRequest request;
        String kind;
        if (open.isPresent()) {
            request = open.get();
            request.setRequestCount(request.getRequestCount() + 1);
            request.setUpdatedAt(Instant.now());
            if (reason != null && !reason.isBlank()) {
                request.setReason(reason);
            }
            if (version != null && !version.isBlank()) {
                request.setVersionConstraint(version);
            }
            kind = "bumped";
        } else {
            request = newRequest(agent, ask, normalized, os, arch, version, reason);
            kind = "created";
        }
        requests.save(request);
        events.publishEvent(new RequestChangedEvent(request.getId(), kind));
        return new Outcome(null, request);
    }

    private BinaryRequest newRequest(Agent agent, Ask ask, String normalized, String os, String arch,
                                     String version, String reason) {
        BinaryRequest r = new BinaryRequest();
        r.setAgent(agent);
        r.setRequestedName(Names.clean(ask.name(), 200));
        r.setNormalizedName(normalized);
        r.setVersionConstraint(version);
        r.setOs(os);
        r.setArch(arch);
        r.setReason(reason);
        r.setCreatedAt(Instant.now());
        r.setUpdatedAt(Instant.now());
        return r;
    }

    @Transactional(readOnly = true)
    public Optional<BinaryRequest> find(Long id) {
        return requests.findById(id);
    }

    @Transactional(readOnly = true)
    public List<BinaryRequest> pending() {
        return requests.findAllByStatusOrderByCreatedAtAsc(RequestStatus.PENDING);
    }

    @Transactional(readOnly = true)
    public List<BinaryRequest> history() {
        return requests.findTop200ByStatusNotOrderByResolvedAtDesc(RequestStatus.PENDING);
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return requests.countByStatus(RequestStatus.PENDING);
    }

    /** Approved artifacts an admin could use to answer this request, best match first. */
    @Transactional(readOnly = true)
    public List<Artifact> suggestMatches(BinaryRequest request) {
        return catalog.search(request.getNormalizedName());
    }

    @Transactional
    public BinaryRequest fulfill(Long requestId, Long artifactId, String admin) {
        BinaryRequest request = require(requestId);
        if (request.getStatus() != RequestStatus.PENDING) {
            return request;
        }
        Artifact artifact = catalog.find(artifactId)
                .orElseThrow(() -> new IllegalArgumentException("No artifact with id " + artifactId));
        request.setStatus(RequestStatus.FULFILLED);
        request.setArtifact(artifact);
        request.setResolvedAt(Instant.now());
        request.setResolvedBy(admin);
        request.setUpdatedAt(Instant.now());
        BinaryRequest saved = requests.save(request);
        events.publishEvent(new RequestResolvedEvent(saved.getId()));
        events.publishEvent(new RequestChangedEvent(saved.getId(), "fulfilled"));
        return saved;
    }

    @Transactional
    public BinaryRequest reject(Long requestId, String note, String admin) {
        BinaryRequest request = require(requestId);
        if (request.getStatus() != RequestStatus.PENDING) {
            return request;
        }
        request.setStatus(RequestStatus.REJECTED);
        request.setAdminNote(Names.clean(note, 1000));
        request.setResolvedAt(Instant.now());
        request.setResolvedBy(admin);
        request.setUpdatedAt(Instant.now());
        BinaryRequest saved = requests.save(request);
        events.publishEvent(new RequestResolvedEvent(saved.getId()));
        events.publishEvent(new RequestChangedEvent(saved.getId(), "rejected"));
        return saved;
    }

    /** The agent that asked takes the request back. */
    @Transactional
    public BinaryRequest cancel(Long requestId, Agent agent) {
        BinaryRequest request = require(requestId);
        if (!request.getAgent().getId().equals(agent.getId())) {
            throw new IllegalArgumentException("That request belongs to another agent");
        }
        if (request.getStatus() != RequestStatus.PENDING) {
            return request;
        }
        request.setStatus(RequestStatus.CANCELLED);
        request.setResolvedAt(Instant.now());
        request.setResolvedBy(agent.getName());
        request.setUpdatedAt(Instant.now());
        BinaryRequest saved = requests.save(request);
        events.publishEvent(new RequestResolvedEvent(saved.getId()));
        events.publishEvent(new RequestChangedEvent(saved.getId(), "cancelled"));
        return saved;
    }

    /**
     * Called after the catalog changed: every pending request that an approved artifact now answers
     * is fulfilled, so agents polling check_request get their download link without the admin
     * having to click through each one.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int autoFulfillPending() {
        int fulfilled = 0;
        for (BinaryRequest request : requests.findAllByStatusOrderByCreatedAtAsc(RequestStatus.PENDING)) {
            CatalogService.Resolution r = catalog.resolve(request.getNormalizedName(),
                    request.getVersionConstraint(), request.getOs(), request.getArch());
            if (r.best() != null) {
                request.setStatus(RequestStatus.FULFILLED);
                request.setArtifact(r.best());
                request.setResolvedAt(Instant.now());
                request.setResolvedBy(AUTO);
                request.setUpdatedAt(Instant.now());
                requests.save(request);
                events.publishEvent(new RequestResolvedEvent(request.getId()));
                events.publishEvent(new RequestChangedEvent(request.getId(), "fulfilled"));
                fulfilled++;
            }
        }
        if (fulfilled > 0) {
            log.info("Fulfilled {} pending request(s) from the updated catalog", fulfilled);
        }
        return fulfilled;
    }

    private BinaryRequest require(Long id) {
        return requests.findById(id).orElseThrow(() -> new IllegalArgumentException("No request with id " + id));
    }
}
