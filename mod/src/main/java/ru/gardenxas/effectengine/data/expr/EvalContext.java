package ru.gardenxas.effectengine.data.expr;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Variable pool handed to {@link Expr}. Values are resolved lazily so that a formula that never
 * mentions a stat never pays for reading it, and so an unknown name can be reported precisely.
 */
public final class EvalContext {

    /** Supplies a variable value on demand. */
    public interface Source {
        Double get(String name);
    }

    private final Map<String, Double> values = new LinkedHashMap<>();
    private final Map<String, Double> resolved = new LinkedHashMap<>();
    private Source dynamic;
    private final Set<String> unknown = new TreeSet<>();
    private boolean strict;

    public EvalContext put(String name, double value) {
        values.put(name, value);
        return this;
    }

    public EvalContext putAll(Map<String, Double> map) {
        values.putAll(map);
        return this;
    }

    public EvalContext dynamic(Source source) {
        dynamic = source;
        return this;
    }

    /** When strict, an unknown variable without a declared default throws instead of yielding 0. */
    public EvalContext strict(boolean value) {
        strict = value;
        return this;
    }

    double variable(String name, Double declaredDefault) {
        Double v = values.get(name);
        if (v == null && dynamic != null) {
            v = dynamic.get(name);
            if (v != null) {
                values.put(name, v);
            }
        }
        if (v == null) {
            v = declaredDefault;
        }
        if (v == null) {
            unknown.add(name);
            if (strict) {
                throw new ExprException("", "unknown variable \"" + name + "\"");
            }
            v = 0d;
        }
        resolved.put(name, v);
        return v;
    }

    /** Variables actually read during the last evaluation, for /carryweight explain. */
    public Map<String, Double> resolved() {
        return resolved;
    }

    public Set<String> unknown() {
        return unknown;
    }

    public Map<String, Double> snapshot() {
        return new LinkedHashMap<>(values);
    }
}
