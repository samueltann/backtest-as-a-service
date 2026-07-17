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
 * One backtest request and its lifecycle: QUEUED -> RUNNING -> COMPLETED/FAILED.
 * The full submitted config is stored so any run is reproducible.
 */
@Entity
@Table(name = "backtest_jobs")
public class BacktestJob {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String strategyId;

    @Lob
    @Column(nullable = false)
    private String paramsJson;

    /** JSON array of symbols (the universe); single-symbol jobs store a 1-element array. */
    @Column(nullable = false, length = 1000)
    private String symbolsJson;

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

    private Instant createdAt;
    private Instant startedAt;
    private Instant finishedAt;

    /** Owner; nullable until auth lands in phase 4. */
    private Long userId;

    protected BacktestJob() {
    }

    public BacktestJob(UUID id, String strategyId, String paramsJson, String symbolsJson,
                       LocalDate startDate, LocalDate endDate, double initialCapital,
                       double commissionBps, double slippageBps, Double positionFraction) {
        this.id = id;
        this.strategyId = strategyId;
        this.paramsJson = paramsJson;
        this.symbolsJson = symbolsJson;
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

    public void markCompleted() {
        this.status = JobStatus.COMPLETED;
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
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public double getInitialCapital() { return initialCapital; }
    public double getCommissionBps() { return commissionBps; }
    public double getSlippageBps() { return slippageBps; }
    public Double getPositionFraction() { return positionFraction; }
    public JobStatus getStatus() { return status; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
}
