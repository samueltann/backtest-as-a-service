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
 * Executes one queued sweep end to end: exports the data the engine needs, builds
 * its sweep config (the base config plus the resolved axes), runs the engine once
 * (it grids the whole product in a single process), and persists the outcome.
 * Runs on the shared backtest executor pool, never on a request thread.
 */
@Component
public class SweepWorker {

    private static final Logger log = LoggerFactory.getLogger(SweepWorker.class);

    private final SweepJobRepository jobs;
    private final MarketDataService marketData;
    private final EngineRunner engineRunner;
    private final SweepCompletionService completion;
    private final ObjectMapper mapper;

    public SweepWorker(SweepJobRepository jobs, MarketDataService marketData,
                       EngineRunner engineRunner, SweepCompletionService completion,
                       ObjectMapper mapper) {
        this.jobs = jobs;
        this.marketData = marketData;
        this.engineRunner = engineRunner;
        this.completion = completion;
        this.mapper = mapper;
    }

    public void execute(UUID jobId) {
        SweepJob job = jobs.findById(jobId).orElse(null);
        if (job == null) {
            return; // deleted while queued
        }
        job.markRunning();
        jobs.saveAndFlush(job);

        try {
            List<String> symbols = mapper.readValue(job.getSymbolsJson(), new TypeReference<List<String>>() {});
            Map<String, Path> dataFiles = new LinkedHashMap<>();
            for (String symbol : symbols) {
                dataFiles.put(symbol, marketData.ensureCsvForEngine(symbol));
            }
            EngineRunner.EngineResult outcome =
                    engineRunner.runSweep(job.getId().toString(), buildSweepConfig(job, dataFiles));

            if (outcome.isSuccess()) {
                completion.complete(job, outcome.results());
            } else {
                completion.fail(job, outcome.errorMessage());
            }
        } catch (Exception e) {
            log.error("Sweep {} failed unexpectedly", jobId, e);
            completion.fail(job, "internal error: " + e.getMessage());
        }
    }

    private JsonNode buildSweepConfig(SweepJob job, Map<String, Path> dataFiles) throws Exception {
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
        // when the key is absent — and re-resolves per cell for swept params.
        if (job.getPositionFraction() != null) {
            config.put("position_fraction", job.getPositionFraction());
        }

        ObjectNode sweep = config.putObject("sweep");
        sweep.set("params", mapper.readTree(job.getAxesJson()));  // [{ name, values:[...] }, ...]
        return config;
    }
}
