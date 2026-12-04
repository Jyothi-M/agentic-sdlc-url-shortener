package com.jyothi.orchestrator.workspace.fake;

import com.jyothi.orchestrator.common.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** In-memory workspace ({@code app.workspace.provider=fake}, the default and what tests use; {@code git} is the real one). */
@Configuration
@ConditionalOnProperty(name = "app.workspace.provider", havingValue = "fake", matchIfMissing = true)
public class FakeWorkspaceConfig {

    @Bean
    public FakeWorkspace fakeWorkspace(AppProperties props) {
        return new FakeWorkspace(props.target().baseRef());
    }
}
