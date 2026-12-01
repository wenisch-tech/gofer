package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tech.wenisch.gofer.entity.AnalysisStatus;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactStatus;
import tech.wenisch.gofer.entity.BinaryRequest;
import tech.wenisch.gofer.entity.DownloadEvent;
import tech.wenisch.gofer.entity.DownloadOutcome;
import tech.wenisch.gofer.entity.RequestStatus;
import tech.wenisch.gofer.repository.ArtifactRepository;
import tech.wenisch.gofer.repository.BinaryRequestRepository;
import tech.wenisch.gofer.repository.DownloadEventRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Aggregates downloads and requests for the statistics page. Volumes are small, so it works in memory. */
@Service
@RequiredArgsConstructor
public class StatisticsService {

    private static final Duration INSTANT_ANSWER = Duration.ofSeconds(2);

    private final DownloadEventRepository downloads;
    private final BinaryRequestRepository requests;
    private final ArtifactRepository artifacts;
    private final Clock clock;

    public enum Range {
        DAY(Duration.ofHours(24)), WEEK(Duration.ofDays(7)), MONTH(Duration.ofDays(30)), ALL(null);

        private final Duration duration;

        Range(Duration duration) {
            this.duration = duration;
        }

        public static Range parse(String value) {
            try {
                return value == null ? WEEK : valueOf(value.toUpperCase());
            } catch (IllegalArgumentException e) {
                return WEEK;
            }
        }
    }

    public record DayPoint(LocalDate date, long downloads, long bytes) {
    }

    public record Ranked(String name, long downloads, long bytes) {
    }

    public record Demand(String name, long asks, long agents, Instant oldest, List<Long> requestIds) {
    }

    public record Funnel(long created, long fulfilled, long rejected, long cancelled, long pending,
                         long answeredInstantly) {
    }

    public record Latency(Long medianSeconds, Long p90Seconds, long samples) {
    }

    public record Catalog(long approved, long discovered, long revoked, long analysed, long analysisFailed) {
    }

    public record Stats(Range range, long downloads, long bytes, long activeAgents, long aborted, long failed,
                        List<DayPoint> perDay, List<Ranked> topTools, List<Ranked> topAgents, List<Demand> unmet,
                        Funnel funnel, Latency timeToFulfil, Catalog catalog) {
    }

    @Transactional(readOnly = true)
    public Stats stats(Range range) {
        Instant now = clock.instant();
        Instant since = range.duration == null ? Instant.EPOCH : now.minus(range.duration);
        List<DownloadEvent> events = downloads.findAllByStartedAtAfter(since);
        List<DownloadEvent> completed = events.stream().filter(e -> e.getOutcome() == DownloadOutcome.COMPLETED).toList();

        long bytes = completed.stream().mapToLong(DownloadEvent::getBytesSent).sum();
        long agentsActive = events.stream().filter(e -> e.getAgent() != null)
                .map(e -> e.getAgent().getId()).distinct().count();
        long aborted = events.stream().filter(e -> e.getOutcome() == DownloadOutcome.ABORTED).count();
        long failed = events.stream().filter(e -> e.getOutcome() == DownloadOutcome.FAILED).count();

        return new Stats(range, completed.size(), bytes, agentsActive, aborted, failed,
                perDay(completed, range, since, now),
                ranked(completed, e -> e.getArtifact().getToolName()),
                ranked(completed, e -> e.getAgent() == null ? "(signed link)" : e.getAgent().getName()),
                unmet(), funnel(since), latency(since), catalog());
    }

    private List<DayPoint> perDay(List<DownloadEvent> completed, Range range, Instant since, Instant now) {
        LocalDate end = now.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate start;
        if (range == Range.ALL) {
            start = completed.stream().map(e -> e.getStartedAt().atZone(ZoneOffset.UTC).toLocalDate())
                    .min(Comparator.naturalOrder()).orElse(end.minusDays(6));
            if (start.isBefore(end.minusDays(89))) {
                start = end.minusDays(89);
            }
        } else {
            start = since.atZone(ZoneOffset.UTC).toLocalDate();
        }
        Map<LocalDate, long[]> buckets = new TreeMap<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            buckets.put(d, new long[2]);
        }
        for (DownloadEvent e : completed) {
            long[] b = buckets.get(e.getStartedAt().atZone(ZoneOffset.UTC).toLocalDate());
            if (b != null) {
                b[0]++;
                b[1] += e.getBytesSent();
            }
        }
        return buckets.entrySet().stream()
                .map(en -> new DayPoint(en.getKey(), en.getValue()[0], en.getValue()[1])).toList();
    }

    private static List<Ranked> ranked(List<DownloadEvent> events, java.util.function.Function<DownloadEvent, String> key) {
        Map<String, long[]> sums = new LinkedHashMap<>();
        for (DownloadEvent e : events) {
            long[] s = sums.computeIfAbsent(key.apply(e), k -> new long[2]);
            s[0]++;
            s[1] += e.getBytesSent();
        }
        return sums.entrySet().stream()
                .map(en -> new Ranked(en.getKey(), en.getValue()[0], en.getValue()[1]))
                .sorted(Comparator.comparingLong(Ranked::downloads).reversed().thenComparing(Ranked::name))
                .limit(10).toList();
    }

    /** What agents keep asking for and nobody has provided yet. */
    private List<Demand> unmet() {
        Map<String, List<BinaryRequest>> byName = requests.findAllByStatusOrderByCreatedAtAsc(RequestStatus.PENDING)
                .stream().collect(Collectors.groupingBy(BinaryRequest::getNormalizedName, LinkedHashMap::new,
                        Collectors.toList()));
        return byName.entrySet().stream()
                .map(en -> new Demand(en.getKey(),
                        en.getValue().stream().mapToLong(BinaryRequest::getRequestCount).sum(),
                        en.getValue().stream().map(r -> r.getAgent().getId()).distinct().count(),
                        en.getValue().stream().map(BinaryRequest::getCreatedAt).min(Comparator.naturalOrder()).orElse(null),
                        en.getValue().stream().map(BinaryRequest::getId).toList()))
                .sorted(Comparator.comparingLong(Demand::asks).reversed().thenComparing(Demand::name))
                .limit(15).toList();
    }

    private Funnel funnel(Instant since) {
        List<BinaryRequest> inRange = requests.findAllByCreatedAtAfter(since);
        long fulfilled = inRange.stream().filter(r -> r.getStatus() == RequestStatus.FULFILLED).count();
        long instant = inRange.stream().filter(StatisticsService::answeredInstantly).count();
        return new Funnel(inRange.size(), fulfilled,
                inRange.stream().filter(r -> r.getStatus() == RequestStatus.REJECTED).count(),
                inRange.stream().filter(r -> r.getStatus() == RequestStatus.CANCELLED).count(),
                requests.countByStatus(RequestStatus.PENDING), instant);
    }

    /** How long agents waited for a human, ignoring requests that were answered on the spot. */
    private Latency latency(Instant since) {
        List<Long> seconds = requests.findAllByCreatedAtAfter(since).stream()
                .filter(r -> r.getStatus() == RequestStatus.FULFILLED && r.getResolvedAt() != null
                        && !answeredInstantly(r))
                .map(r -> Duration.between(r.getCreatedAt(), r.getResolvedAt()).getSeconds())
                .sorted().toList();
        if (seconds.isEmpty()) {
            return new Latency(null, null, 0);
        }
        return new Latency(percentile(seconds, 0.5), percentile(seconds, 0.9), seconds.size());
    }

    /** The catalog had the binary when the agent asked, so nobody had to wait for a human. */
    static boolean answeredInstantly(BinaryRequest r) {
        return r.getStatus() == RequestStatus.FULFILLED && RequestService.AUTO.equals(r.getResolvedBy())
                && r.getResolvedAt() != null
                && Duration.between(r.getCreatedAt(), r.getResolvedAt()).compareTo(INSTANT_ANSWER) <= 0;
    }

    static long percentile(List<Long> sorted, double p) {
        int index = (int) Math.ceil(p * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private Catalog catalog() {
        List<Artifact> all = artifacts.findAll();
        return new Catalog(
                all.stream().filter(a -> a.getStatus() == ArtifactStatus.APPROVED).count(),
                all.stream().filter(a -> a.getStatus() == ArtifactStatus.DISCOVERED).count(),
                all.stream().filter(a -> a.getStatus() == ArtifactStatus.REVOKED).count(),
                all.stream().filter(a -> a.getAnalysisStatus() == AnalysisStatus.DONE).count(),
                all.stream().filter(a -> a.getAnalysisStatus() == AnalysisStatus.FAILED).count());
    }

    @Transactional(readOnly = true)
    public List<DownloadEvent> recent(int page, int size) {
        return downloads.findAllByOrderByStartedAtDesc(PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 200)))
                .getContent();
    }

    @Transactional(readOnly = true)
    public long totalDownloadEvents() {
        return downloads.count();
    }

    /** Per-artifact and per-agent counts of completed downloads, keyed by id. */
    @Transactional(readOnly = true)
    public Map<Long, Long> downloadsByArtifact() {
        return toMap(downloads.countByArtifact(DownloadOutcome.COMPLETED));
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> downloadsByAgent() {
        return toMap(downloads.countByAgent(DownloadOutcome.COMPLETED));
    }

    private static Map<Long, Long> toMap(List<Object[]> rows) {
        Map<Long, Long> map = new LinkedHashMap<>();
        for (Object[] row : rows) {
            map.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        return map;
    }

    /** The download log of a range as CSV, for spreadsheets. */
    @Transactional(readOnly = true)
    public String csv(Range range) {
        Instant since = range.duration == null ? Instant.EPOCH : clock.instant().minus(range.duration);
        List<DownloadEvent> events = downloads.findAllByStartedAtAfter(since).stream()
                .sorted(Comparator.comparing(DownloadEvent::getStartedAt).reversed()).toList();
        StringBuilder sb = new StringBuilder("time,agent,tool,version,os,arch,file,channel,outcome,bytes,duration_ms,remote\n");
        for (DownloadEvent e : events) {
            Artifact a = e.getArtifact();
            sb.append(String.join(",",
                    csv(e.getStartedAt().toString()), csv(e.getAgent() == null ? "" : e.getAgent().getName()),
                    csv(a.getToolName()), csv(a.getVersion()), csv(a.getOs()), csv(a.getArch()),
                    csv(a.getFileName()), csv(e.getChannel().name()), csv(e.getOutcome().name()),
                    String.valueOf(e.getBytesSent()), String.valueOf(e.getDurationMs()),
                    csv(Objects.toString(e.getRemoteAddress(), "")))).append('\n');
        }
        return sb.toString();
    }

    private static String csv(String value) {
        String v = value == null ? "" : value;
        // Spreadsheets run cells that start with these as formulas.
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    static List<String> emptyList() {
        return new ArrayList<>();
    }
}
