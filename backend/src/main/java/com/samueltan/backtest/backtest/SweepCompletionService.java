package com.samueltan.backtest.backtest;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists a sweep's terminal outcome in its own transaction. Kept separate from
 * {@link SweepWorker} (and {@link SweepService}) so the @Transactional boundary is
 * honoured via the bean proxy rather than bypassed by self-invocation, and so
 * neither the worker nor the service form a circular dependency.
 */
@Service
public class SweepCompletionService {

    private final SweepJobRepository jobs;

    public SweepCompletionService(SweepJobRepository jobs) {
        this.jobs = jobs;
    }

    @Transactional
    public void complete(SweepJob job, JsonNode grid) {
        job.markCompleted(grid.toString());
        jobs.save(job);
    }

    @Transactional
    public void fail(SweepJob job, String message) {
        job.markFailed(message);
        jobs.save(job);
    }
}
