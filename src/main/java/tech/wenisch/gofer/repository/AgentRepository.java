package tech.wenisch.gofer.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tech.wenisch.gofer.entity.Agent;

import java.util.List;
import java.util.Optional;

public interface AgentRepository extends JpaRepository<Agent, Long> {

    Optional<Agent> findByTokenHash(String tokenHash);

    boolean existsByNameIgnoreCase(String name);

    List<Agent> findAllByOrderByNameAsc();
}
