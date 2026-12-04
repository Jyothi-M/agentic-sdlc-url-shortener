package com.jyothi.orchestrator.artifact;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** An immutable artifact version: no setters, never updated. */
@Entity
@Table(name = "artifact_version")
class ArtifactVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private UUID runId;
    private String key;
    private int version;
    private String sha256;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String content;

    private String producedByStage;
    private Integer generation;
    private Long producedByAttempt;
    private String actor;
    private Long supersedes;
    private Instant createdAt;

    protected ArtifactVersion() {}

    ArtifactVersion(UUID runId, String key, int version, String sha256, String content, String producedByStage,
                    Integer generation, Long producedByAttempt, String actor, Long supersedes, Instant createdAt) {
        this.runId = runId;
        this.key = key;
        this.version = version;
        this.sha256 = sha256;
        this.content = content;
        this.producedByStage = producedByStage;
        this.generation = generation;
        this.producedByAttempt = producedByAttempt;
        this.actor = actor;
        this.supersedes = supersedes;
        this.createdAt = createdAt;
    }

    ArtifactRef toRef() {
        return new ArtifactRef(id, runId, key, version, sha256, com.jyothi.orchestrator.common.Json.parse(content),
                producedByStage, generation, producedByAttempt, actor, supersedes, createdAt);
    }

    Long id() {
        return id;
    }
}
