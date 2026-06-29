package com.samueltan.backtest.backtest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.samueltan.backtest.backtest.BacktestService.CapacityExceededException;
import com.samueltan.backtest.backtest.BacktestService.JobNotFoundException;
import com.samueltan.backtest.backtest.dto.SweepDtos.SweepDetail;
import com.samueltan.backtest.backtest.dto.SweepRequest;
import com.samueltan.backtest.market.MarketDataService;
import com.samueltan.backtest.strategy.StrategyCatalogService;
import com.samueltan.backtest.strategy.StrategyCatalogService.InvalidStrategyException;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates and persists parameter sweeps, hands them to the worker pool, and
 * assembles API views. Like backtests, submission returns immediately (202) and
 * the client polls. The centered, catalog-clamped value lists are resolved here
 * (the backend owns the catalog bounds) and the grid is bounded before queueing.
 */
@Service
public class SweepService {

    private static final Logger log = LoggerFactory.getLogger(SweepService.class);

    static final int MAX_CELLS = 225;
    static final int DEFAULT_POINTS = 9;
    static final double DEFAULT_WIDTH = 0.5;   // ±25% around the selected value

    private final SweepJobRepository jobs;
    private final StrategyCatalogService catalog;
    private final MarketDataService marketData;
    private final SweepWorker worker;
    private final TaskExecutor executor;
    private final ObjectMapper mapper;

    public SweepService(SweepJobRepository jobs, StrategyCatalogService catalog,
                        MarketDataService marketData, SweepWorker worker,
                        @Qualifier("backtestExecutor") TaskExecutor executor, ObjectMapper mapper) {
        this.jobs = jobs;
        this.catalog = catalog;
        this.marketData = marketData;
        this.worker = worker;
        this.executor = executor;
        this.mapper = mapper;
    }

    /** Sweeps queued or mid-run when the server died can never finish. */
    @PostConstruct
    void failOrphanedSweeps() {
        List<SweepJob> orphans = jobs.findByStatusIn(List.of(JobStatus.QUEUED, JobStatus.RUNNING));
        for (SweepJob job : orphans) {
            job.markFailed("server restarted before the sweep finished");
        }
        if (!orphans.isEmpty()) {
            jobs.saveAll(orphans);
            log.info("Marked {} orphaned sweep(s) as FAILED", orphans.size());
        }
    }

    public SweepDetail submit(SweepRequest request, Long userId) {
        List<String> symbols = request.symbols().stream()
                .map(s -> s.toUpperCase(Locale.ROOT))
                .distinct()
                .toList();
        catalog.validateParams(request.strategyId(), request.params());
        catalog.validateSymbols(request.strategyId(), symbols);
        for (String symbol : symbols) {
            marketData.bars(symbol, request.startDate(), request.endDate()); // throws if unknown
        }

        List<String> sweepParams = request.sweepParams().stream().distinct().toList();
        if (sweepParams.size() < 1 || sweepParams.size() > 2) {
            throw new InvalidStrategyException("explore between 1 and 2 distinct parameters");
        }
        int points = request.points() != null ? request.points() : DEFAULT_POINTS;
        double width = request.width() != null ? request.width() : DEFAULT_WIDTH;
        if (points < 2 || points > 25) {
            throw new InvalidStrategyException("points must be between 2 and 25");
        }
        if (width <= 0.0 || width > 4.0) {
            throw new InvalidStrategyException("width must be in (0, 4]");
        }

        ArrayNode axes = mapper.createArrayNode();
        long totalCells = 1;
        for (String name : sweepParams) {
            Object baseValue = request.params().get(name);
            if (!(baseValue instanceof Number number)) {
                // paramSchema below would also reject an undeclared name; this guards
                // a declared-but-absent base value before we expand the axis.
                catalog.paramSchema(request.strategyId(), name);
                throw new InvalidStrategyException("missing base value for swept parameter: " + name);
            }
            List<Number> values =
                    catalog.centeredValues(request.strategyId(), name, number.doubleValue(), points, width);
            if (values.size() < 2) {
                throw new InvalidStrategyException(
                        "parameter " + name + " has no room to vary around " + baseValue);
            }
            ObjectNode axis = axes.addObject();
            axis.put("name", name);
            ArrayNode valuesNode = axis.putArray("values");
            for (Number value : values) {
                if (value instanceof Long longValue) {
                    valuesNode.add(longValue.longValue());
                } else {
                    valuesNode.add(value.doubleValue());
                }
            }
            totalCells *= values.size();
        }
        if (totalCells > MAX_CELLS) {
            throw new InvalidStrategyException(
                    "sweep grid too large (" + totalCells + " cells, max " + MAX_CELLS
                            + "); reduce the number of points");
        }

        SweepJob job = new SweepJob(
                UUID.randomUUID(),
                request.strategyId(),
                writeJson(request.params()),
                writeJson(symbols),
                axes.toString(),
                request.startDate(),
                request.endDate(),
                request.initialCapital(),
                request.commissionBps(),
                request.slippageBps(),
                request.positionFraction());
        job.setUserId(userId);
        jobs.save(job);

        UUID jobId = job.getId();
        try {
            executor.execute(() -> worker.execute(jobId));
        } catch (RejectedExecutionException e) {
            job.markFailed("server is at capacity, try again later");
            jobs.save(job);
            throw new CapacityExceededException();
        }
        return toDetail(job);
    }

    /** Sweeps are scoped to their owner: another user's id behaves like a 404. */
    @Transactional(readOnly = true)
    public SweepDetail get(UUID id, Long userId) {
        SweepJob job = jobs.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new JobNotFoundException(id));
        return toDetail(job);
    }

    private SweepDetail toDetail(SweepJob job) {
        JsonNode grid = job.getGridJson() == null ? null : readJson(job.getGridJson());
        return new SweepDetail(job.getId(), job.getStrategyId(), readJson(job.getParamsJson()),
                readSymbols(job.getSymbolsJson()), job.getStartDate(), job.getEndDate(),
                job.getInitialCapital(), job.getCommissionBps(), job.getSlippageBps(),
                job.getPositionFraction(), axisNames(job.getAxesJson()), job.getStatus(),
                job.getErrorMessage(), job.getCreatedAt(), job.getStartedAt(), job.getFinishedAt(), grid);
    }

    private List<String> axisNames(String axesJson) {
        List<String> names = new ArrayList<>();
        for (JsonNode axis : readJson(axesJson)) {
            names.add(axis.get("name").asText());
        }
        return names;
    }

    private String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("unserializable value", e);
        }
    }

    private JsonNode readJson(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("corrupt stored JSON", e);
        }
    }

    private List<String> readSymbols(String json) {
        try {
            return mapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("corrupt stored symbols", e);
        }
    }
}
