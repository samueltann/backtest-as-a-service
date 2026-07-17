package com.samueltan.backtest.backtest.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record BacktestRequest(
        @NotBlank String strategyId,
        Map<String, Object> params,
        @NotEmpty List<@NotBlank String> symbols,
        @NotNull LocalDate startDate,
        @NotNull LocalDate endDate,
        @NotNull @Positive Double initialCapital,
        @PositiveOrZero double commissionBps,
        @PositiveOrZero double slippageBps,
        // null => the engine auto-sizes equal-weight across the strategy's
        // concurrent positions; an explicit value must be in (0, 1].
        @Positive @DecimalMax("1.0") Double positionFraction) {

    public BacktestRequest {
        if (params == null) {
            params = Map.of();
        }
    }

    @AssertTrue(message = "startDate must be before endDate")
    public boolean isDateRangeValid() {
        return startDate == null || endDate == null || startDate.isBefore(endDate);
    }
}
