#pragma once

#include <optional>
#include <string>
#include <utility>
#include <vector>

#include <nlohmann/json.hpp>

#include "bt/data_handler.hpp"
#include "bt/date.hpp"

namespace bt {

// Backtest configuration, parsed and validated from the JSON the backend writes.
// A run operates on a universe of one or more symbols, each with its own CSV.
struct Config {
    std::string strategy_id;
    nlohmann::json strategy_params;

    // The universe: (symbol, data_file) pairs. from_json populates this from
    // the "symbols" array.
    std::vector<std::pair<std::string, std::string>> universe;

    Date start_date;
    Date end_date;
    double initial_capital = 100000.0;
    double commission_bps = 0.0;
    double slippage_bps = 0.0;
    // Absent => run_backtest auto-sizes equal-weight across the strategy's
    // max concurrent positions; present => used as-is, validated in (0, 1].
    std::optional<double> position_fraction;

    static Config from_json(const nlohmann::json& j);
};

// Runs the full event loop and returns the results document:
// { "symbols": [...], "strategy": {...}, "position_fraction": <effective>,
//   "metrics": {...}, "equity_curve": [[date, equity], ...], "trades": [...] }
// position_fraction echoes the fraction the run actually used, whether it was
// given explicitly or auto-derived.
nlohmann::json run_backtest(const Config& config);

// Runs the event loop against an already-loaded universe. The handler is rewound
// first, so one MultiCsvDataHandler built from load_universe() can be replayed
// across many parameter combinations without re-reading CSVs (see run_sweep).
nlohmann::json run_backtest(const Config& config, MultiCsvDataHandler& data);

// Runs a 1- or 2-parameter sweep. `request` is a normal config plus a "sweep"
// block listing each varied parameter's explicit values:
//   "sweep": { "params": [ { "name": "fast_period", "values": [6,8,10] }, ... ] }
// Loads the universe once and runs the cartesian product (bounded), returning:
//   { "strategy_id", "base_params", "symbols", "axes": [{name, values}],
//     "cells": [ { "params": {...}, "metrics": {...} | "error": "..." } ] }
// A cell whose parameter combination is invalid carries an "error" instead of
// "metrics" rather than aborting the whole sweep.
nlohmann::json run_sweep(const nlohmann::json& request);

}  // namespace bt
