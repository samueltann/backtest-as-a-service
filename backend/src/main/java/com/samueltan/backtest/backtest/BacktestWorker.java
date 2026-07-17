package com.samueltan.backtest.backtest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.samueltan.backtest.engine.EngineRunner;
import com.samueltan.backtest.market.MarketDataService;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Executes one queued job end to end: exports the data the engine needs,
 * builds its config, runs the process, and persists the outcome. Runs on the
 * backtest executor pool, never on a request thread.
 */
@Component
public class BacktestWorker {

    private static final Logger log = LoggerFactory.getLogger(BacktestWorker.class);

    private final BacktestJobRepository jobs;
    private final MarketDataService marketData;
    private final EngineRunner engineRunner;
    private final JobCompletionService completion;
    private final ObjectMapper mapper;

    public BacktestWorker(BacktestJobRepository jobs, MarketDataService marketData,
                          EngineRunner engineRunner, JobCompletionService completion,
                          ObjectMapper mapper) {
        this.jobs = jobs;
        this.marketData = marketData;
        this.engineRunner = engineRunner;
        this.completion = completion;
        this.mapper = mapper;
    }

    public void execute(UUID jobId) {
        BacktestJob job = jobs.findById(jobId).orElse(null);
        if (job == null) {
            return; // deleted while queued
        }
        job.markRunning();
        jobs.saveAndFlush(job);

        try {
            // Export each symbol's CSV (the per-symbol cache lock keeps this
            // safe when several workers share a symbol) and keep insertion order.
            List<String> symbols = mapper.readValue(job.getSymbolsJson(), new TypeReference<List<String>>() {});
            Map<String, Path> dataFiles = new LinkedHashMap<>();
            for (String symbol : symbols) {
                dataFiles.put(symbol, marketData.ensureCsvForEngine(symbol));
            }
            EngineRunner.EngineResult outcome =
                    engineRunner.run(job.getId().toString(), buildEngineConfig(job, dataFiles));

            if (outcome.isSuccess()) {
                // Result row and COMPLETED status committed together.
                completion.complete(job, outcome.results());
            } else {
                completion.fail(job, outcome.errorMessage());
            }
        } catch (Exception e) {
            log.error("Backtest {} failed unexpectedly", jobId, e);
            completion.fail(job, "internal error: " + e.getMessage());
        }
    }

    private JsonNode buildEngineConfig(BacktestJob job, Map<String, Path> dataFiles) throws Exception {
        ObjectNode strategy = mapper.createObjectNode();
        strategy.put("id", job.getStrategyId());
        strategy.set("params", mapper.readTree(job.getParamsJson()));

        ObjectNode config = mapper.createObjectNode();
        config.set("strategy", strategy);
        ArrayNode symbols = config.putArray("symbols");
        for (Map.Entry<String, Path> entry : dataFiles.entrySet()) {
            ObjectNode s = symbols.addObject();
            s.put("symbol", entry.getKey());
            s.put("data_file", entry.getValue().toAbsolutePath().toString());
        }
        config.put("start_date", job.getStartDate().toString());
        config.put("end_date", job.getEndDate().toString());
        config.put("initial_capital", job.getInitialCapital());
        config.put("commission_bps", job.getCommissionBps());
        config.put("slippage_bps", job.getSlippageBps());
        // Omitted (not null) when unset: the engine auto-sizes equal-weight only
        // when the key is absent from config.json.
        if (job.getPositionFraction() != null) {
            config.put("position_fraction", job.getPositionFraction());
        }
        return config;
    }
}
