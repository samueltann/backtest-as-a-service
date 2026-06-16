#pragma once

#include <string>
#include <utility>
#include <vector>

#include <nlohmann/json.hpp>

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
    double position_fraction = 0.95;

    static Config from_json(const nlohmann::json& j);
};

// Runs the full event loop and returns the results document:
// { "symbols": [...], "strategy": {...}, "metrics": {...},
//   "equity_curve": [[date, equity], ...], "trades": [...] }
nlohmann::json run_backtest(const Config& config);

}  // namespace bt
