package com.samueltan.backtest.backtest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SweepJobRepository extends JpaRepository<SweepJob, UUID> {

    Optional<SweepJob> findByIdAndUserId(UUID id, Long userId);

    List<SweepJob> findByStatusIn(List<JobStatus> statuses);
}
