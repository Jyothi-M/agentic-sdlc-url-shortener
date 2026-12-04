package com.jyothi.orchestrator.gate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Resolves gate references. {@code policy:no-secrets} and {@code builtin:compiles} are full names;
 * {@code artifact-present:design-doc} is the parameterized gate {@code artifact-present} with argument
 * {@code design-doc}. Full names win.
 */
@Component
public class GateRegistry {

    private final Map<String, Gate> gates;

    public GateRegistry(List<Gate> gates) {
        this.gates = gates.stream().collect(Collectors.toMap(Gate::name, Function.identity()));
    }

    public record Resolved(Gate gate, String argument) {}

    public Optional<Resolved> resolve(String reference) {
        Gate exact = gates.get(reference);
        if (exact != null && !exact.parameterized()) {
            return Optional.of(new Resolved(exact, null));
        }
        int colon = reference.indexOf(':');
        if (colon > 0) {
            Gate parameterized = gates.get(reference.substring(0, colon));
            if (parameterized != null && parameterized.parameterized()) {
                return Optional.of(new Resolved(parameterized, reference.substring(colon + 1)));
            }
        }
        return Optional.empty();
    }

    public boolean exists(String reference) {
        return resolve(reference).isPresent();
    }

    public GateResult evaluate(String reference, GateContext context) {
        Resolved resolved = resolve(reference).orElseThrow(() -> new IllegalArgumentException("unknown gate " + reference));
        return resolved.gate().evaluate(context, resolved.argument());
    }
}
