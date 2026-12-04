package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.gate.Gate;
import com.jyothi.orchestrator.gate.GateContext;
import com.jyothi.orchestrator.gate.GateResult;
import com.jyothi.orchestrator.workspace.Diff;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Each policy as the gate {@code policy:<name>}, plus {@code policy:no-violations} over a {@code policy-report}. */
@Configuration
public class PolicyGates {

    private final PolicyService policies;

    PolicyGates(PolicyService policies) {
        this.policies = policies;
    }

    private Gate policyGate(Policy policy) {
        return new Gate() {
            @Override
            public String name() {
                return "policy:" + policy.name();
            }

            @Override
            public GateResult evaluate(GateContext ctx, String argument) {
                if (ctx.diff() == null) {
                    return GateResult.pass();
                }
                Diff diff = ctx.diff().get();
                PolicyInput input = policies.input(diff, diff.fromRef(), ctx.headRef(), ctx.runBaseRef(),
                        ctx.stage().writeScope(), Set.of());
                return GateResult.of(policy.evaluate(input), policy.hard());
            }
        };
    }

    @Bean Gate allowedPathsGate() { return policyGate(new AllowedPathsPolicy()); }

    @Bean Gate writeScopeGate() { return policyGate(new WriteScopePolicy()); }

    @Bean Gate appliedMigrationsGate() { return policyGate(new AppliedMigrationsPolicy()); }

    @Bean Gate secretsGate() { return policyGate(new SecretsPolicy()); }

    @Bean Gate diffSizeGate() { return policyGate(new DiffSizePolicy()); }

    @Bean
    Gate noViolationsGate() {
        return new Gate() {
            @Override
            public String name() {
                return "policy:no-violations";
            }

            @Override
            public GateResult evaluate(GateContext ctx, String argument) {
                return ctx.artifact("policy-report").map(report -> {
                    List<Finding> findings = new ArrayList<>();
                    report.content().path("violations").forEach(v -> findings.add(new Finding(
                            v.path("rule").asText(), v.path("location").asText(null), v.path("message").asText())));
                    return GateResult.of(findings, true);
                }).orElse(GateResult.fail("no-violations", "no policy-report"));
            }
        };
    }
}
