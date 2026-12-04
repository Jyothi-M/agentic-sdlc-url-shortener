package com.jyothi.orchestrator.workspace.git;

import com.jyothi.orchestrator.common.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The git workspace ({@code app.workspace.provider=git}): real worktrees of {@code app.target.repo-path}, gh for PRs. */
@Configuration
@ConditionalOnProperty(name = "app.workspace.provider", havingValue = "git")
public class GitWorkspaceConfig {

    @Bean
    public GitWorkspace gitWorkspace(AppProperties props) {
        return new GitWorkspace(props.target(), props.workspace().git(), props.workspace().github());
    }
}
