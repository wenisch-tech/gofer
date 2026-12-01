package tech.wenisch.gofer.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tech.wenisch.gofer.entity.DownloadEvent;
import tech.wenisch.gofer.entity.DownloadOutcome;

import java.time.Instant;
import java.util.List;

public interface DownloadEventRepository extends JpaRepository<DownloadEvent, Long> {

    Page<DownloadEvent> findAllByOrderByStartedAtDesc(Pageable pageable);

    List<DownloadEvent> findAllByStartedAtAfter(Instant since);

    long countByArtifactId(Long artifactId);

    long countByAgentId(Long agentId);

    @Query("select e.artifact.id, count(e) from DownloadEvent e where e.outcome = :outcome group by e.artifact.id")
    List<Object[]> countByArtifact(@Param("outcome") DownloadOutcome outcome);

    @Query("select e.agent.id, count(e) from DownloadEvent e where e.agent is not null and e.outcome = :outcome group by e.agent.id")
    List<Object[]> countByAgent(@Param("outcome") DownloadOutcome outcome);
}
