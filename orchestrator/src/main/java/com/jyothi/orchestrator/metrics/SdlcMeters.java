package com.jyothi.orchestrator.metrics;

import com.jyothi.orchestrator.run.RunEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Micrometer meters (docs/ARCHITECTURE.md §15), fed by the engine's events. Visible at {@code /actuator/metrics}. */
@Component
class SdlcMeters {

    private final MeterRegistry registry;

    SdlcMeters(MeterRegistry registry) {
        this.registry = registry;
    }

    @EventListener
    void on(RunEvent e) {
        String stage = e.stageId() == null ? "none" : e.stageId();
        switch (e.type()) {
            case RUN_STARTED -> registry.counter("sdlc.runs.started").increment();
            case RUN_COMPLETED -> {
                String outcome = e.outcome().toLowerCase();
                registry.counter("sdlc.runs.completed", "outcome", outcome).increment();
                if (e.duration() != null) {
                    registry.timer("sdlc.run.duration", "outcome", outcome).record(e.duration());
                }
            }
            case STAGE_ATTEMPT_FINISHED -> registry.timer("sdlc.stage.duration", "stage", stage, "outcome", e.outcome())
                    .record(e.duration());
            case RETRY -> registry.counter("sdlc.stage.retries", "stage", stage).increment();
            case FALLBACK -> registry.counter("sdlc.stage.fallbacks", "stage", stage).increment();
            case REPLAN -> registry.counter("sdlc.replans", "stage", stage).increment();
            case ROLLBACK -> registry.counter("sdlc.rollbacks", "stage", stage).increment();
            case AGENT_CALL -> {
                registry.counter("sdlc.agent.calls", "agent", e.agent()).increment();
                registry.counter("sdlc.agent.tokens", "agent", e.agent()).increment(e.tokens());
            }
            case HUMAN_WAIT -> registry.timer("sdlc.human.wait", "checkpoint", stage).record(e.duration());
            case CHANGED -> { }
        }
    }
}
