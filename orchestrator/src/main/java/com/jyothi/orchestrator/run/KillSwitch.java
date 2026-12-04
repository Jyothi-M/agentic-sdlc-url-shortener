package com.jyothi.orchestrator.run;

import com.jyothi.orchestrator.common.AppProperties;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/** Global safe-stop: while engaged, new runs are refused and running ones are halted at the next dispatch. */
@Component
public class KillSwitch {

    private final AtomicBoolean engaged;

    KillSwitch(AppProperties props) {
        this.engaged = new AtomicBoolean(props.safety().killSwitch());
    }

    public boolean engaged() {
        return engaged.get();
    }

    void set(boolean value) {
        engaged.set(value);
    }
}
