package com.jyothi.orchestrator.approval;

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

/** What a human decided at a checkpoint, and which artifact versions they were shown. */
@Entity
@Table(name = "human_action")
class HumanAction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    UUID runId;
    String stageId;
    Integer generation;
    String action;
    String actor;
    String comment;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    String shownArtifactIds;

    Instant createdAt;

    protected HumanAction() {}

    HumanAction(UUID runId, String stageId, Integer generation, String action, String actor, String comment,
                String shownArtifactIds, Instant createdAt) {
        this.runId = runId;
        this.stageId = stageId;
        this.generation = generation;
        this.action = action;
        this.actor = actor;
        this.comment = comment;
        this.shownArtifactIds = shownArtifactIds;
        this.createdAt = createdAt;
    }
}
