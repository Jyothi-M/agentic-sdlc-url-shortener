package com.jyothi.orchestrator.testsupport;

import com.jyothi.orchestrator.common.AppProperties;
import java.util.Map;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** {@link AppProperties} bound the way Spring binds them (defaults applied), from a few overrides. */
public final class TestProps {

    private TestProps() {}

    public static AppProperties of(Map<String, String> overrides) {
        return new Binder(new MapConfigurationPropertySource(overrides)).bindOrCreate("app", AppProperties.class);
    }
}
