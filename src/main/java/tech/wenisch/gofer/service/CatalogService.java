package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.event.CatalogChangedEvent;
import tech.wenisch.gofer.repository.ArtifactRepository;
import tech.wenisch.gofer.util.Names;
import tech.wenisch.gofer.util.Versions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Searching, resolving and administering the artifacts agents may download. */
@Slf4j
@Service
@RequiredArgsConstructor
public class CatalogService {

    /** Platform assumed when an agent does not say which one it runs on. */
    static final String DEFAULT_OS = "linux";
    static final String DEFAULT_ARCH = "amd64";

    private final ArtifactRepository artifacts;
    private final ApplicationEventPublisher events;

    /** Result of {@link #resolve}: the pick, plus the other matches in preference order. */
    public record Resolution(Artifact best, List<Artifact> candidates) {
    }

    @Transactional(readOnly = true)
    public List<Artifact> all() {
        return artifacts.findAllByOrderByToolNameAscVersionDesc();
    }

    @Transactional(readOnly = true)
    public Optional<Artifact> find(Long id) {
        return artifacts.findById(id);
    }

    @Transactional(readOnly = true)
    public List<Artifact> servable() {
        return artifacts.findAllByStatus(ArtifactStatus.APPROVED).stream()
                .filter(Artifact::isServable).toList();
    }

    /** Servable artifacts grouped by tool name, in alphabetical order. */
    @Transactional(readOnly = true)
    public Map<String, List<Artifact>> servableByTool() {
        Map<String, List<Artifact>> grouped = new LinkedHashMap<>();
        servable().stream()
                .sorted(Comparator.comparing(Artifact::getToolName)
                        .thenComparing((a, b) -> Versions.compare(b.getVersion(), a.getVersion())))
                .forEach(a -> grouped.computeIfAbsent(a.getToolName(), k -> new ArrayList<>()).add(a));
        return grouped;
    }

    /** Free-text search over names, aliases and descriptions of servable artifacts. */
    @Transactional(readOnly = true)
    public List<Artifact> search(String query) {
        String q = Names.normalize(query);
        List<Artifact> servable = servable();
        if (q.isEmpty()) {
            return servable.stream().sorted(byToolThenVersion()).toList();
        }
        record Scored(Artifact artifact, int score) {
        }
        return servable.stream()
                .map(a -> new Scored(a, score(a, q, query == null ? "" : query.toLowerCase())))
                .filter(s -> s.score() > 0)
                .sorted(Comparator.comparingInt(Scored::score).reversed()
                        .thenComparing(s -> s.artifact().getToolName())
                        .thenComparing((x, y) -> Versions.compare(y.artifact().getVersion(), x.artifact().getVersion())))
                .map(Scored::artifact)
                .toList();
    }

    private static int score(Artifact a, String q, String rawLower) {
        int best = 0;
        for (String name : namesOf(a)) {
            if (name.equals(q)) {
                best = Math.max(best, 100);
            } else if (name.startsWith(q)) {
                best = Math.max(best, 70);
            } else if (name.contains(q)) {
                best = Math.max(best, 50);
            }
        }
        if (best == 0) {
            String hay = ((a.getSummary() == null ? "" : a.getSummary()) + " "
                    + String.join(" ", a.getCapabilities())).toLowerCase();
            if (hay.contains(rawLower.trim())) {
                best = 20;
            }
        }
        return best;
    }

    /** Every normalised name an artifact answers to. */
    static List<String> namesOf(Artifact a) {
        List<String> names = new ArrayList<>();
        names.add(Names.normalize(a.getToolName()));
        if (a.getDisplayName() != null) {
            names.add(Names.normalize(a.getDisplayName()));
        }
        a.getAliases().forEach(alias -> names.add(Names.normalize(alias)));
        return names;
    }

    /**
     * The best servable artifact for a name, version constraint and platform. Blank platform values
     * mean linux/amd64, since that is what agents run on unless they say otherwise.
     */
    @Transactional(readOnly = true)
    public Resolution resolve(String name, String versionConstraint, String os, String arch) {
        String wanted = Names.normalize(name);
        String wantOs = Names.normalizeOs(os).equals("any") ? DEFAULT_OS : Names.normalizeOs(os);
        String wantArch = Names.normalizeArch(arch).equals("any") ? DEFAULT_ARCH : Names.normalizeArch(arch);
        if (wanted.isEmpty()) {
            return new Resolution(null, List.of());
        }

        record Candidate(Artifact artifact, int platform) {
        }
        List<Candidate> matches = new ArrayList<>();
        for (Artifact a : servable()) {
            if (!namesOf(a).contains(wanted)) {
                continue;
            }
            if (!Versions.matches(versionConstraint, a.getVersion())) {
                continue;
            }
            int osScore = a.getOs().equals(wantOs) ? 2 : a.getOs().equals(Artifact.ANY) ? 1 : -1;
            int archScore = a.getArch().equals(wantArch) ? 2 : a.getArch().equals(Artifact.ANY) ? 1 : -1;
            if (osScore < 0 || archScore < 0) {
                continue;
            }
            matches.add(new Candidate(a, osScore * 10 + archScore));
        }
        matches.sort(Comparator.comparingInt(Candidate::platform).reversed()
                .thenComparing((x, y) -> Versions.compare(y.artifact().getVersion(), x.artifact().getVersion())));
        List<Artifact> ordered = matches.stream().map(Candidate::artifact).toList();
        return new Resolution(ordered.isEmpty() ? null : ordered.get(0), ordered);
    }

    /** Versions of one tool that can be downloaded, newest first. */
    @Transactional(readOnly = true)
    public List<String> versionsOf(String toolName) {
        return servable().stream()
                .filter(a -> a.getToolName().equals(toolName))
                .map(Artifact::getVersion)
                .distinct()
                .sorted((x, y) -> Versions.compare(y, x))
                .toList();
    }

    private static Comparator<Artifact> byToolThenVersion() {
        return Comparator.comparing(Artifact::getToolName)
                .thenComparing((x, y) -> Versions.compare(y.getVersion(), x.getVersion()));
    }

    // ── Administration ──────────────────────────────────────────────────────────────────────────

    @Transactional
    public Artifact save(Artifact artifact) {
        artifact.setUpdatedAt(Instant.now());
        Artifact saved = artifacts.save(artifact);
        changed(saved, "saved");
        return saved;
    }

    @Transactional
    public Artifact approve(Long id) {
        Artifact a = require(id);
        a.setStatus(ArtifactStatus.APPROVED);
        a.setApprovedAt(Instant.now());
        a.setUpdatedAt(Instant.now());
        Artifact saved = artifacts.save(a);
        changed(saved, "approved");
        return saved;
    }

    @Transactional
    public Artifact revoke(Long id) {
        Artifact a = require(id);
        a.setStatus(ArtifactStatus.REVOKED);
        a.setUpdatedAt(Instant.now());
        Artifact saved = artifacts.save(a);
        changed(saved, "revoked");
        return saved;
    }

    /** What an admin may edit by hand. Editing the description locks it against AI overwrites. */
    public record MetadataUpdate(String toolName, String displayName, String version, String os, String arch,
                                 List<String> aliases, String summary, List<String> capabilities,
                                 String usage, List<String> requires) {
    }

    @Transactional
    public Artifact update(Long id, MetadataUpdate in) {
        Artifact a = require(id);
        if (in.toolName() != null && !in.toolName().isBlank()) {
            a.setToolName(Names.normalize(in.toolName()));
        }
        if (in.displayName() != null) {
            a.setDisplayName(Names.clean(in.displayName(), 200));
        }
        if (in.version() != null) {
            a.setVersion(Names.clean(in.version(), 100));
        }
        if (in.os() != null) {
            a.setOs(Names.normalizeOs(in.os()));
        }
        if (in.arch() != null) {
            a.setArch(Names.normalizeArch(in.arch()));
        }
        if (in.aliases() != null) {
            a.setAliases(cleanList(in.aliases(), 20, 100));
        }
        if (in.summary() != null) {
            a.setSummary(Names.clean(in.summary(), 2000));
        }
        if (in.capabilities() != null) {
            a.setCapabilities(cleanList(in.capabilities(), 30, 200));
        }
        if (in.usage() != null) {
            a.setUsage(Names.clean(in.usage(), 4000));
        }
        if (in.requires() != null) {
            a.setRequires(cleanList(in.requires(), 10, 100));
        }
        a.setDescriptionLockedByAdmin(true);
        a.setUpdatedAt(Instant.now());
        Artifact saved = artifacts.save(a);
        changed(saved, "edited");
        return saved;
    }

    @Transactional
    public Artifact setDescriptionLocked(Long id, boolean locked) {
        Artifact a = require(id);
        a.setDescriptionLockedByAdmin(locked);
        return artifacts.save(a);
    }

    /** Removes the catalog entry only; the caller deletes the S3 object. */
    @Transactional
    public void delete(Long id) {
        Artifact a = require(id);
        artifacts.delete(a);
        events.publishEvent(new CatalogChangedEvent(id, "deleted"));
    }

    private Artifact require(Long id) {
        return artifacts.findById(id).orElseThrow(() -> new IllegalArgumentException("No artifact with id " + id));
    }

    private void changed(Artifact artifact, String reason) {
        events.publishEvent(new CatalogChangedEvent(artifact.getId(), reason));
    }

    static List<String> cleanList(List<String> values, int maxItems, int maxLength) {
        return values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(v -> Names.clean(v, maxLength))
                .distinct()
                .limit(maxItems)
                .toList();
    }
}
