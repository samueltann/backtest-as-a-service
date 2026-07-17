package com.samueltan.backtest.backtest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One parameter-sweep request and its lifecycle: QUEUED -> RUNNING ->
 * COMPLETED/FAILED. Mirrors {@link BacktestJob} but for a 1- or 2-parameter grid:
 * the base config is stored alongside the resolved sweep axes (the exact value
 * lists handed to the engine), and the engine's grid output lands in {@code gridJson}.
 */
@Entity
@Table(name = "sweep_jobs")
public class SweepJob {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String strategyId;

    /** The base strategy params; swept params are overridden per cell by the engine. */
    @Lob
    @Column(nullable = false)
    private String paramsJson;

    /** JSON array of symbols (the universe). */
    @Column(nullable = false, length = 1000)
    private String symbolsJson;

    /** Resolved sweep axes: [{ "name": "...", "values": [...] }, ...]. */
    @Lob
    @Column(nullable = false)
    private String axesJson;

    private LocalDate startDate;
    private LocalDate endDate;
    private double initialCapital;
    private double commissionBps;
    private double slippageBps;

    /** Null => the engine auto-sizes equal-weight (position_fraction omitted from config.json). */
    private Double positionFraction;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobStatus status;

    @Column(length = 2000)
    private String errorMessage;

    /** The engine's grid document; null until COMPLETED. */
    @Lob
    private String gridJson;

    private Instant createdAt;
    private Instant startedAt;
    private Instant finishedAt;

    private Long userId;

    protected SweepJob() {
    }

    public SweepJob(UUID id, String strategyId, String paramsJson, String symbolsJson,
                    String axesJson, LocalDate startDate, LocalDate endDate, double initialCapital,
                    double commissionBps, double slippageBps, Double positionFraction) {
        this.id = id;
        this.strategyId = strategyId;
        this.paramsJson = paramsJson;
        this.symbolsJson = symbolsJson;
        this.axesJson = axesJson;
        this.startDate = startDate;
        this.endDate = endDate;
        this.initialCapital = initialCapital;
        this.commissionBps = commissionBps;
        this.slippageBps = slippageBps;
        this.positionFraction = positionFraction;
        this.status = JobStatus.QUEUED;
        this.createdAt = Instant.now();
    }

    public void markRunning() {
        this.status = JobStatus.RUNNING;
        this.startedAt = Instant.now();
    }

    public void markCompleted(String gridJson) {
        this.status = JobStatus.COMPLETED;
        this.gridJson = gridJson;
        this.finishedAt = Instant.now();
    }

    public void markFailed(String message) {
        this.status = JobStatus.FAILED;
        this.errorMessage = message;
        this.finishedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getStrategyId() { return strategyId; }
    public String getParamsJson() { return paramsJson; }
    public String getSymbolsJson() { return symbolsJson; }
    public String getAxesJson() { return axesJson; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public double getInitialCapital() { return initialCapital; }
    public double getCommissionBps() { return commissionBps; }
    public double getSlippageBps() { return slippageBps; }
    public Double getPositionFraction() { return positionFraction; }
    public JobStatus getStatus() { return status; }
    public String getErrorMessage() { return errorMessage; }
    public String getGridJson() { return gridJson; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
}
