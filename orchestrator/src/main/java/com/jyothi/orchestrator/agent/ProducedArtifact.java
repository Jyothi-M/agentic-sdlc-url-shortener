package com.jyothi.orchestrator.agent;

import com.fasterxml.jackson.databind.JsonNode;

public record ProducedArtifact(String key, JsonNode content) {}
