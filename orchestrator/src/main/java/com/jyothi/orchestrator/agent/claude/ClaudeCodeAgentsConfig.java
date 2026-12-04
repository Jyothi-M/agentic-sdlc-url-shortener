package com.jyothi.orchestrator.agent.claude;

import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.workspace.Workspace;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the headless Claude Code agents under the names {@code sdlc.yml} uses
 * ({@code app.agents.provider=claude-code}). Tests keep the default {@code fake}.
 */
@Configuration
@ConditionalOnProperty(name = "app.agents.provider", havingValue = "claude-code")
public class ClaudeCodeAgentsConfig {

    @Bean
    public PromptTemplates promptTemplates() {
        return new PromptTemplates();
    }

    @Bean
    public ClaudeCodeAgent claudeCodeAnalysisAgent(AppProperties props, Workspace workspace, PromptTemplates prompts) {
        return new ClaudeCodeAgent("claude-code-analysis", ClaudeProfile.ANALYSIS, props.agents().claude(), workspace, prompts);
    }

    @Bean
    public ClaudeCodeAgent claudeCodeAgent(AppProperties props, Workspace workspace, PromptTemplates prompts) {
        return new ClaudeCodeAgent("claude-code", ClaudeProfile.CODE, props.agents().claude(), workspace, prompts);
    }

    @Bean
    public ClaudeCodeAgent claudeCodeConservativeAgent(AppProperties props, Workspace workspace, PromptTemplates prompts) {
        return new ClaudeCodeAgent("claude-code-conservative", ClaudeProfile.CONSERVATIVE, props.agents().claude(),
                workspace, prompts);
    }
}
