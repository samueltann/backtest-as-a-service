package com.samueltan.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.samueltan.backtest.engine.EngineRunner;
import com.samueltan.backtest.strategy.StrategyCatalogService;
import com.samueltan.backtest.strategy.StrategyCatalogService.InvalidStrategyException;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the centered, catalog-clamped value-list generation that backs a
 * parameter sweep. Uses a stubbed catalog so it needs no engine binary or Spring
 * context — the behaviour under test is pure arithmetic against the schema bounds.
 */
class SweepRangeTest {

    private static final String CATALOG_JSON = """
            [
              {"id":"sma_crossover","name":"SMA Crossover","min_symbols":1,"max_symbols":1,
               "params":[
                 {"name":"fast_period","label":"Fast period","type":"int","default":10,"min":2,"max":500},
                 {"name":"slow_period","label":"Slow period","type":"int","default":50,"min":3,"max":1000}
               ]},
              {"id":"bollinger_meanrev","name":"Bollinger","min_symbols":1,"max_symbols":1,
               "params":[
                 {"name":"period","label":"Band period","type":"int","default":20,"min":5,"max":500},
                 {"name":"num_std","label":"Std deviations","type":"number","default":2.0,"min":0.5,"max":5.0}
               ]}
            ]
            """;

    private final StrategyCatalogService catalog = stubbedCatalog();

    private static StrategyCatalogService stubbedCatalog() {
        ObjectMapper mapper = new ObjectMapper();
        EngineRunner stub = new EngineRunner(null, mapper) {
            @Override
            public JsonNode listStrategies() {
                try {
                    return mapper.readTree(CATALOG_JSON);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        };
        return new StrategyCatalogService(stub);
    }

    @Test
    void intValuesAreSymmetricAscendingAndContainTheBase() {
        List<Number> values = catalog.centeredValues("sma_crossover", "fast_period", 10, 9, 0.5);
        assertThat(values).extracting(Number::longValue)
                .containsExactly(6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L);
    }

    @Test
    void valuesClampToTheCatalogMaximumAndDeduplicate() {
        List<Number> values = catalog.centeredValues("sma_crossover", "fast_period", 500, 9, 0.5);
        assertThat(values).extracting(Number::longValue)
                .isSorted()
                .doesNotHaveDuplicates()
                .allMatch(v -> v >= 2 && v <= 500)   // never escapes the catalog range
                .endsWith(500L)                       // the boundary value is reached
                .hasSizeLessThan(9);                  // upper neighbors collapse onto 500
    }

    @Test
    void valuesClampToTheCatalogMinimum() {
        List<Number> values = catalog.centeredValues("sma_crossover", "fast_period", 2, 9, 0.5);
        assertThat(values).extracting(Number::longValue)
                .isSorted()
                .doesNotHaveDuplicates()
                .startsWith(2L)
                .allMatch(v -> v >= 2);
    }

    @Test
    void numberParamsStepFractionally() {
        List<Number> values = catalog.centeredValues("bollinger_meanrev", "num_std", 2.0, 5, 0.5);
        assertThat(values).extracting(Number::doubleValue)
                .containsExactly(1.5, 1.75, 2.0, 2.25, 2.5);
    }

    @Test
    void unknownParameterIsRejected() {
        assertThatThrownBy(() -> catalog.centeredValues("sma_crossover", "bogus", 10, 9, 0.5))
                .isInstanceOf(InvalidStrategyException.class)
                .hasMessageContaining("bogus");
    }
}
