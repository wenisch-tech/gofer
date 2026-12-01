package tech.wenisch.gofer.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tech.wenisch.gofer.entity.Artifact;
import tech.wenisch.gofer.entity.ArtifactStatus;

import java.util.List;
import java.util.Optional;

public interface ArtifactRepository extends JpaRepository<Artifact, Long> {

    Optional<Artifact> findByS3Key(String s3Key);

    List<Artifact> findAllByStatus(ArtifactStatus status);

    List<Artifact> findAllByOrderByToolNameAscVersionDesc();

    long countByStatus(ArtifactStatus status);
}
