package com.jyothi.orchestrator.artifact;

/** Who produced an artifact: a stage attempt (stage, generation, attempt id) or a human/system actor. */
public record ArtifactProducer(String stageId, Integer generation, Long attemptId, String actor) {

    public static ArtifactProducer actor(String actor) {
        return new ArtifactProducer(null, null, null, actor);
    }
}
