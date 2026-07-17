package com.samueltan.backtest.backtest.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * A parameter-sweep request: the same fields as a single backtest plus the 1-2
 * parameters to explore. {@code params} carries the base (center) values; the
 * backend expands {@code sweepParams} into value lists centered on them.
 * {@code points}/{@code width} are optional knobs for grid resolution and span.
 */
public record SweepRequest(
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
        @Positive @DecimalMax("1.0") Double positionFraction,
        @NotEmpty @Size(min = 1, max = 2, message = "explore between 1 and 2 parameters")
        List<@NotBlank String> sweepParams,
        Integer points,
        Double width) {

    public SweepRequest {
        if (params == null) {
            params = Map.of();
        }
    }

    @AssertTrue(message = "startDate must be before endDate")
    public boolean isDateRangeValid() {
        return startDate == null || endDate == null || startDate.isBefore(endDate);
    }
}
