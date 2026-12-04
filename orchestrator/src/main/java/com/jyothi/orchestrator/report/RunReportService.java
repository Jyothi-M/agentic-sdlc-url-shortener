package com.jyothi.orchestrator.report;

import com.jyothi.orchestrator.artifact.ArtifactService;
import com.jyothi.orchestrator.artifact.DecisionService;
import com.jyothi.orchestrator.audit.AuditLog;
import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.run.RunEvent;
import com.jyothi.orchestrator.run.RunQueries;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Regenerates {@code <app.reports.dir>/<runId>.md} after every committed transition: written to a temp file in the
 * same directory and atomically renamed, so a reader never sees a half-written report.
 */
@Service
public class RunReportService {

    private static final Logger log = LoggerFactory.getLogger(RunReportService.class);

    private final RunQueries runs;
    private final ArtifactService artifacts;
    private final DecisionService decisions;
    private final AuditLog audit;
    private final Path dir;
    private final Map<UUID, Object> locks = new ConcurrentHashMap<>();

    RunReportService(RunQueries runs, ArtifactService artifacts, DecisionService decisions, AuditLog audit,
                     AppProperties props) {
        this.runs = runs;
        this.artifacts = artifacts;
        this.decisions = decisions;
        this.audit = audit;
        this.dir = Path.of(props.reports().dir());
    }

    public String render(UUID runId) {
        return RunReportRenderer.render(new ReportData(runs.view(runId), artifacts.all(runId), decisions.all(runId),
                audit.events(runId), audit.verify(runId)));
    }

    public Path path(UUID runId) {
        return dir.resolve(runId + ".md");
    }

    @EventListener
    void onChange(RunEvent event) {
        if (event.type() != RunEvent.Type.CHANGED) {
            return;
        }
        try {
            write(event.runId());
        } catch (RuntimeException | IOException e) {
            log.warn("could not write the report of run {}", event.runId(), e);
        }
    }

    public Path write(UUID runId) throws IOException {
        synchronized (locks.computeIfAbsent(runId, k -> new Object())) {
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, runId + "-", ".md.tmp");
            try {
                Files.writeString(tmp, render(runId), StandardCharsets.UTF_8);
                return Files.move(tmp, path(runId), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }
}
