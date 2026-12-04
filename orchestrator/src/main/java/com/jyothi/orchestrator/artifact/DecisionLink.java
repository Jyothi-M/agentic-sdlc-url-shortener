package com.jyothi.orchestrator.artifact;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;

/** A row of {@code decision_artifact}: decision → artifact version, as INPUT or OUTPUT. */
@Entity
@Table(name = "decision_artifact")
@IdClass(DecisionLink.Key.class)
class DecisionLink {

    @Id
    Long decisionId;

    @Id
    Long artifactVersionId;

    @Id
    String role;

    protected DecisionLink() {}

    DecisionLink(Long decisionId, Long artifactVersionId, String role) {
        this.decisionId = decisionId;
        this.artifactVersionId = artifactVersionId;
        this.role = role;
    }

    static class Key implements Serializable {
        Long decisionId;
        Long artifactVersionId;
        String role;

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(decisionId, k.decisionId)
                    && Objects.equals(artifactVersionId, k.artifactVersionId) && Objects.equals(role, k.role);
        }

        @Override
        public int hashCode() {
            return Objects.hash(decisionId, artifactVersionId, role);
        }
    }
}
