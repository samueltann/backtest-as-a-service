package com.samueltan.backtest.strategy;

import com.fasterxml.jackson.databind.JsonNode;
import com.samueltan.backtest.engine.EngineRunner;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Caches the strategy catalog the engine reports via --list-strategies.
 * The engine is the single source of truth for which strategies exist and
 * what parameters they take; the backend validates requests against this
 * schema and the frontend renders its forms from it.
 */
@Service
public class StrategyCatalogService {

    private final EngineRunner engineRunner;
    private volatile JsonNode catalog;

    public StrategyCatalogService(EngineRunner engineRunner) {
        this.engineRunner = engineRunner;
    }

    public JsonNode catalog() {
        JsonNode local = catalog;
        if (local == null) {
            synchronized (this) {
                if (catalog == null) {
                    catalog = engineRunner.listStrategies();
                }
                local = catalog;
            }
        }
        return local;
    }

    public JsonNode findStrategy(String id) {
        for (JsonNode strategy : catalog()) {
            if (strategy.get("id").asText().equals(id)) {
                return strategy;
            }
        }
        throw new InvalidStrategyException("unknown strategy: " + id);
    }

    /**
     * Validates user-supplied params against the strategy's schema: every
     * declared param must be present, numeric, and within [min, max]; no
     * undeclared params are allowed.
     */
    public void validateParams(String strategyId, Map<String, Object> params) {
        JsonNode schema = findStrategy(strategyId).get("params");

        for (JsonNode param : schema) {
            String name = param.get("name").asText();
            Object value = params.get(name);
            if (!(value instanceof Number number)) {
                throw new InvalidStrategyException("missing or non-numeric param: " + name);
            }
            double v = number.doubleValue();
            if ("int".equals(param.get("type").asText()) && v != Math.floor(v)) {
                throw new InvalidStrategyException("param " + name + " must be an integer");
            }
            if (v < param.get("min").asDouble() || v > param.get("max").asDouble()) {
                throw new InvalidStrategyException("param " + name + " out of range ["
                        + param.get("min").asDouble() + ", " + param.get("max").asDouble() + "]");
            }
        }

        for (String key : params.keySet()) {
            boolean declared = false;
            for (JsonNode param : schema) {
                if (param.get("name").asText().equals(key)) {
                    declared = true;
                    break;
                }
            }
            if (!declared) {
                throw new InvalidStrategyException("unexpected param: " + key);
            }
        }
    }

    /**
     * Validates the requested universe size against the strategy's declared
     * symbol-count bounds (min_symbols/max_symbols from the engine catalog).
     * Bounds default to 1/1 when absent, so a catalog without the fields keeps
     * the old single-symbol behaviour.
     */
    public void validateSymbols(String strategyId, List<String> symbols) {
        JsonNode strategy = findStrategy(strategyId);
        int min = strategy.has("min_symbols") ? strategy.get("min_symbols").asInt() : 1;
        int max = strategy.has("max_symbols") ? strategy.get("max_symbols").asInt() : 1;
        int n = symbols.size();
        if (n < min) {
            throw new InvalidStrategyException(strategyId + " requires at least " + min
                    + plural(min) + ", got " + n);
        }
        if (n > max) {
            throw new InvalidStrategyException(strategyId + " accepts at most " + max
                    + plural(max) + ", got " + n);
        }
    }

    /** The schema node for one parameter of a strategy; throws if undeclared. */
    public JsonNode paramSchema(String strategyId, String paramName) {
        for (JsonNode param : findStrategy(strategyId).get("params")) {
            if (param.get("name").asText().equals(paramName)) {
                return param;
            }
        }
        throw new InvalidStrategyException(
                "unknown parameter '" + paramName + "' for strategy " + strategyId);
    }

    /**
     * Generates the value list for a swept parameter: {@code points} values
     * centered on {@code base}, spaced to span ±(width/2) of the base value,
     * clamped to the catalog [min, max] and deduplicated. Integer parameters get
     * integer-valued steps (at least 1). The returned list may be shorter than
     * {@code points} when clamping or rounding collapses neighboring values — the
     * caller (a sweep) treats that as a valid, smaller axis. This lives in the
     * backend because it owns the catalog bounds; the engine just runs the
     * explicit value lists it is handed.
     */
    public List<Number> centeredValues(String strategyId, String paramName,
                                       double base, int points, double width) {
        JsonNode param = paramSchema(strategyId, paramName);
        double min = param.get("min").asDouble();
        double max = param.get("max").asDouble();
        boolean isInt = "int".equals(param.get("type").asText());
        if (points < 1) {
            points = 1;
        }

        double span = Math.abs(base) * width;                 // total neighborhood width
        double step = points > 1 ? span / (points - 1) : 0.0;
        if (isInt) {
            step = Math.max(1.0, Math.round(step));           // integer params move in whole steps
        }

        double center = (points - 1) / 2.0;
        LinkedHashSet<Number> values = new LinkedHashSet<>(); // ascending, deduplicated
        for (int i = 0; i < points; i++) {
            double v = base + step * (i - center);
            v = Math.max(min, Math.min(max, v));              // clamp into the catalog range
            values.add(isInt ? (Number) Math.round(v) : (Number) v);
        }
        return new ArrayList<>(values);
    }

    private static String plural(int count) {
        return count == 1 ? " symbol" : " symbols";
    }

    public static class InvalidStrategyException extends RuntimeException {
        public InvalidStrategyException(String message) {
            super(message);
        }
    }
}
