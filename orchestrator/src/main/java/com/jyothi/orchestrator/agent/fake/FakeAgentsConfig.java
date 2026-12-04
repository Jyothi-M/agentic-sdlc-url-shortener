package com.jyothi.orchestrator.agent.fake;

import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.workspace.Workspace;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers fake agents under the names {@code sdlc.yml} uses ({@code app.agents.provider=fake}, the default and what
 * tests use; {@code claude-code} selects the headless Claude Code agents). Lets the whole engine run end to end with no model and no credentials.
 */
@Configuration
@ConditionalOnProperty(name = "app.agents.provider", havingValue = "fake", matchIfMissing = true)
public class FakeAgentsConfig {

    @Bean
    public FakeAgentScripts fakeAgentScripts() {
        return new FakeAgentScripts();
    }

    @Bean
    public FakeAgent claudeCodeAnalysisAgent(FakeAgentScripts scripts, Workspace workspace, AppClock clock) {
        return new FakeAgent("claude-code-analysis", scripts, workspace, clock);
    }

    @Bean
    public FakeAgent claudeCodeAgent(FakeAgentScripts scripts, Workspace workspace, AppClock clock) {
        return new FakeAgent("claude-code", scripts, workspace, clock);
    }

    @Bean
    public FakeAgent claudeCodeConservativeAgent(FakeAgentScripts scripts, Workspace workspace, AppClock clock) {
        return new FakeAgent("claude-code-conservative", scripts, workspace, clock);
    }
}
