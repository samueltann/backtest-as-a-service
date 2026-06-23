package com.samueltan.backtest.backtest.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.samueltan.backtest.backtest.JobStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class SweepDtos {

    private SweepDtos() {
    }

    /**
     * Full sweep detail. {@code grid} is the engine's output
     * ({@code { axes, cells:[{params, metrics|error}], base_params, ... }}) and is
     * present only when COMPLETED. The config fields plus each cell's params let
     * the client reconstruct a single backtest when drilling into a cell.
     */
    public record SweepDetail(
            UUID id,
            String strategyId,
            JsonNode params,
            List<String> symbols,
            LocalDate startDate,
            LocalDate endDate,
            double initialCapital,
            double commissionBps,
            double slippageBps,
            double positionFraction,
            List<String> sweepParams,
            JobStatus status,
            String errorMessage,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt,
            JsonNode grid) {
    }
}
