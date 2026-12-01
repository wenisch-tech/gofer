package tech.wenisch.gofer.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tech.wenisch.gofer.entity.Agent;
import tech.wenisch.gofer.entity.BinaryRequest;
import tech.wenisch.gofer.entity.RequestStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BinaryRequestRepository extends JpaRepository<BinaryRequest, Long> {

    List<BinaryRequest> findAllByStatusOrderByCreatedAtAsc(RequestStatus status);

    List<BinaryRequest> findTop200ByStatusNotOrderByResolvedAtDesc(RequestStatus status);

    Optional<BinaryRequest> findFirstByAgentAndNormalizedNameAndOsAndArchAndStatus(
            Agent agent, String normalizedName, String os, String arch, RequestStatus status);

    List<BinaryRequest> findAllByNormalizedNameAndStatus(String normalizedName, RequestStatus status);

    long countByStatus(RequestStatus status);

    long countByCreatedAtAfter(Instant since);

    List<BinaryRequest> findAllByCreatedAtAfter(Instant since);

    List<BinaryRequest> findAllByAgentOrderByCreatedAtDesc(Agent agent);
}
