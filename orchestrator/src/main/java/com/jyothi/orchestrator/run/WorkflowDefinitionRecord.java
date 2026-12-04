package com.jyothi.orchestrator.run;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A workflow version a run can pin (the YAML source is kept). */
@Entity
@Table(name = "workflow_definition")
class WorkflowDefinitionRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    String name;
    int version;
    String sha256;
    String source;
    Instant createdAt;

    protected WorkflowDefinitionRecord() {}

    WorkflowDefinitionRecord(String name, int version, String sha256, String source, Instant createdAt) {
        this.name = name;
        this.version = version;
        this.sha256 = sha256;
        this.source = source;
        this.createdAt = createdAt;
    }
}
