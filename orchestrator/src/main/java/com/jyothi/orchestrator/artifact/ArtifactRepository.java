package com.jyothi.orchestrator.artifact;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface ArtifactRepository extends JpaRepository<ArtifactVersion, Long> {

    List<ArtifactVersion> findByRunIdOrderByIdAsc(UUID runId);

    Optional<ArtifactVersion> findFirstByRunIdAndKeyOrderByVersionDesc(UUID runId, String key);
}
