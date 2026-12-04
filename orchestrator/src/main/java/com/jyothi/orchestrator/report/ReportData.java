package com.jyothi.orchestrator.report;

import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.DecisionRecord;
import com.jyothi.orchestrator.audit.AuditChain;
import com.jyothi.orchestrator.audit.AuditEvent;
import com.jyothi.orchestrator.run.RunViews.RunView;
import java.util.List;

/** Everything a run report shows, gathered in one place so rendering is a pure function. */
public record ReportData(RunView run, List<ArtifactRef> artifacts, List<DecisionRecord> decisions,
                         List<AuditEvent> audit, AuditChain.Verification verification) {}
