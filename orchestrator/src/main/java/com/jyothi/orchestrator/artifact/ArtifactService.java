package com.jyothi.orchestrator.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.Json;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Creates and reads artifact versions. A new version of a key gets {@code version = previous + 1} and
 * {@code supersedes = previous}; nothing is ever overwritten. Callers serialize per run (the engine holds the
 * run lock), so version numbers can't race.
 */
@Service
public class ArtifactService {

    private final ArtifactRepository repository;
    private final AppClock clock;

    ArtifactService(ArtifactRepository repository, AppClock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public ArtifactRef create(UUID runId, String key, JsonNode content, ArtifactProducer producer) {
        String canonical = Json.canonical(content);
        Optional<ArtifactVersion> previous = repository.findFirstByRunIdAndKeyOrderByVersionDesc(runId, key);
        int version = previous.map(p -> p.toRef().version() + 1).orElse(1);
        ArtifactVersion saved = repository.save(new ArtifactVersion(runId, key, version, Json.sha256(canonical),
                canonical, producer.stageId(), producer.generation(), producer.attemptId(), producer.actor(),
                previous.map(ArtifactVersion::id).orElse(null), clock.instant()));
        return saved.toRef();
    }

    public Optional<ArtifactRef> find(long id) {
        return repository.findById(id).map(ArtifactVersion::toRef);
    }

    public List<ArtifactRef> findAll(Collection<Long> ids) {
        return repository.findAllById(ids).stream().map(ArtifactVersion::toRef).toList();
    }

    public List<ArtifactRef> all(UUID runId) {
        return repository.findByRunIdOrderByIdAsc(runId).stream().map(ArtifactVersion::toRef).toList();
    }

    public Optional<ArtifactRef> latest(UUID runId, String key) {
        return repository.findFirstByRunIdAndKeyOrderByVersionDesc(runId, key).map(ArtifactVersion::toRef);
    }

    /**
     * The latest version of every key among <em>valid</em> artifacts: those made by humans or the system
     * (no attempt), and those made by one of {@code validAttemptIds}. The engine decides which attempts are
     * valid (succeeded, in a generation that was not invalidated).
     */
    public Map<String, ArtifactRef> latestValid(UUID runId, Set<Long> validAttemptIds) {
        Map<String, ArtifactRef> latest = new LinkedHashMap<>();
        for (ArtifactRef ref : all(runId)) {
            boolean valid = ref.producedByAttempt() == null || validAttemptIds.contains(ref.producedByAttempt());
            if (valid) {
                latest.merge(ref.key(), ref, (a, b) -> a.version() >= b.version() ? a : b);
            }
        }
        return latest;
    }
}
