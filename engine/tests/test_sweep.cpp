#include <catch2/catch_amalgamated.hpp>

#include <cstdio>
#include <string>
#include <vector>

#include "bt/date.hpp"
#include "bt/engine.hpp"
#include "test_helpers.hpp"

using namespace bt;
using Catch::Approx;
using nlohmann::json;
using bt::test::from_closes;
using bt::test::write_csv;

namespace {

// A series with two trend reversals so an SMA crossover actually trades.
const std::vector<double> kCloses = {
    10, 10, 11, 12, 13, 14, 15, 16, 17, 18,  // rising
    17, 16, 15, 14, 13, 12, 11, 10, 9,  8,   // falling
    9,  10, 11, 12, 13, 14, 15, 16};         // rising again

// Builds a sweep request (the normal config form plus a "sweep" block) over one
// symbol whose CSV lives at `path`.
json sweep_request(const std::string& path, const json& sweep_params,
                   int fast = 3, int slow = 10) {
    return {{"strategy", {{"id", "sma_crossover"},
                          {"params", {{"fast_period", fast}, {"slow_period", slow}}}}},
            {"symbols", json::array({{{"symbol", "AAA"}, {"data_file", path}}})},
            {"start_date", "2024-01-01"},
            {"end_date", "2024-12-31"},
            {"initial_capital", 100000.0},
            {"sweep", {{"params", sweep_params}}}};
}

// The cell whose params equal the given coordinates, or null if absent.
json find_cell(const json& grid, int fast, int slow) {
    for (const auto& cell : grid["cells"]) {
        if (cell["params"]["fast_period"].get<int>() == fast &&
            cell["params"]["slow_period"].get<int>() == slow)
            return cell;
    }
    return json{};
}

}  // namespace

TEST_CASE("sweep grids the cartesian product and matches a standalone run at the center") {
    auto path = write_csv("bt_sweep_a.csv", from_closes(kCloses));

    json grid = run_sweep(sweep_request(path, json::array({
        {{"name", "fast_period"}, {"values", json::array({2, 3, 4})}},
        {{"name", "slow_period"}, {"values", json::array({8, 10})}},
    })));

    // Shape: 3 x 2 = 6 cells, two axes echoed back for the UI.
    REQUIRE(grid["axes"].size() == 2);
    REQUIRE(grid["axes"][0]["name"] == "fast_period");
    REQUIRE(grid["axes"][0]["values"].size() == 3);
    REQUIRE(grid["axes"][1]["values"].size() == 2);
    REQUIRE(grid["cells"].size() == 6);
    REQUIRE(grid["symbols"].size() == 1);
    REQUIRE(grid["symbols"][0] == "AAA");

    // The cell at the base params must equal a standalone backtest of those same
    // params — proving the sweep reuses the loaded universe without state leaking
    // between cells (it runs after several other cells on the shared handler).
    Config c;
    c.universe = {{"AAA", path}};
    c.strategy_id = "sma_crossover";
    c.strategy_params = {{"fast_period", 3}, {"slow_period", 10}};
    c.start_date = Date::parse("2024-01-01");
    c.end_date = Date::parse("2024-12-31");
    c.initial_capital = 100000.0;
    json single = run_backtest(c);

    json cell = find_cell(grid, 3, 10);
    REQUIRE_FALSE(cell.is_null());
    REQUIRE(cell.contains("metrics"));
    REQUIRE(cell["metrics"]["num_trades"].get<int>() == single["metrics"]["num_trades"].get<int>());
    REQUIRE(cell["metrics"]["total_return"].get<double>() ==
            Approx(single["metrics"]["total_return"].get<double>()));
    REQUIRE(cell["metrics"]["final_equity"].get<double>() ==
            Approx(single["metrics"]["final_equity"].get<double>()));
    REQUIRE(cell["metrics"]["sharpe"].get<double>() ==
            Approx(single["metrics"]["sharpe"].get<double>()));

    std::remove(path.c_str());
}

TEST_CASE("a one-parameter sweep yields a line of cells") {
    auto path = write_csv("bt_sweep_line.csv", from_closes(kCloses));

    json grid = run_sweep(sweep_request(path, json::array({
        {{"name", "fast_period"}, {"values", json::array({2, 3, 4, 5})}},
    })));

    REQUIRE(grid["axes"].size() == 1);
    REQUIRE(grid["cells"].size() == 4);
    for (const auto& cell : grid["cells"]) REQUIRE(cell.contains("metrics"));

    std::remove(path.c_str());
}

TEST_CASE("an invalid parameter combination fails only its own cell") {
    auto path = write_csv("bt_sweep_invalid.csv", from_closes(kCloses));

    // fast=12 with slow in {8,10} violates fast < slow; those two cells must carry
    // an error while the rest still compute.
    json grid = run_sweep(sweep_request(path, json::array({
        {{"name", "fast_period"}, {"values", json::array({2, 3, 12})}},
        {{"name", "slow_period"}, {"values", json::array({8, 10})}},
    })));

    REQUIRE(grid["cells"].size() == 6);
    REQUIRE(find_cell(grid, 12, 8).contains("error"));
    REQUIRE(find_cell(grid, 12, 10).contains("error"));
    REQUIRE(find_cell(grid, 2, 8).contains("metrics"));
    REQUIRE(find_cell(grid, 3, 10).contains("metrics"));

    std::remove(path.c_str());
}

TEST_CASE("sweeping top_k re-resolves auto position sizing per cell") {
    // No position_fraction anywhere: each cell must size at 0.95 / its own top_k,
    // so every cell has to match a standalone auto-sized run of the same params.
    // If resolution happened once from the base config, the cell whose top_k
    // differs from the base would mis-size its concurrent holdings and diverge.
    auto x = write_csv("bt_sweep_topk_x.csv", from_closes({10, 10, 10, 10, 10, 10, 10, 10}));
    auto y = write_csv("bt_sweep_topk_y.csv", from_closes({10, 10, 20, 20, 20, 20, 25, 25}));
    auto z = write_csv("bt_sweep_topk_z.csv", from_closes({10, 10, 12, 12, 30, 30, 30, 30}));

    json request = {{"strategy", {{"id", "xs_momentum"},
                                  {"params", {{"lookback", 2}, {"top_k", 1}}}}},
                    {"symbols", json::array({{{"symbol", "X"}, {"data_file", x}},
                                             {{"symbol", "Y"}, {"data_file", y}},
                                             {{"symbol", "Z"}, {"data_file", z}}})},
                    {"start_date", "2024-01-01"},
                    {"end_date", "2024-12-31"},
                    {"initial_capital", 100000.0},
                    {"sweep", {{"params", json::array({
                        {{"name", "top_k"}, {"values", json::array({1, 2})}},
                    })}}}};

    json grid = run_sweep(request);
    REQUIRE(grid["cells"].size() == 2);

    for (const auto& cell : grid["cells"]) {
        Config c;
        c.universe = {{"X", x}, {"Y", y}, {"Z", z}};
        c.strategy_id = "xs_momentum";
        c.strategy_params = {{"lookback", 2}, {"top_k", cell["params"]["top_k"].get<int>()}};
        c.start_date = Date::parse("2024-01-01");
        c.end_date = Date::parse("2024-12-31");
        c.initial_capital = 100000.0;
        json single = run_backtest(c);

        REQUIRE(cell["metrics"]["final_equity"].get<double>() ==
                Approx(single["metrics"]["final_equity"].get<double>()));
        REQUIRE(cell["metrics"]["num_trades"].get<int>() ==
                single["metrics"]["num_trades"].get<int>());
    }

    // Sanity: the two cells genuinely trade differently (top_k=2 holds Y and Z
    // concurrently), so the per-cell comparison above has teeth.
    REQUIRE(grid["cells"][0]["metrics"]["final_equity"].get<double>() !=
            Approx(grid["cells"][1]["metrics"]["final_equity"].get<double>()));

    std::remove(x.c_str());
    std::remove(y.c_str());
    std::remove(z.c_str());
}

TEST_CASE("sweep rejects malformed requests") {
    auto path = write_csv("bt_sweep_bad.csv", from_closes(kCloses));

    SECTION("an oversized grid is refused before running") {
        json values = json::array();
        for (int v = 2; v <= 17; ++v) values.push_back(v);  // 16 values
        // 16 x 15 = 240 > 225
        json slow = json::array();
        for (int v = 20; v <= 34; ++v) slow.push_back(v);   // 15 values
        REQUIRE_THROWS_AS(run_sweep(sweep_request(path, json::array({
                              {{"name", "fast_period"}, {"values", values}},
                              {{"name", "slow_period"}, {"values", slow}},
                          }))),
                          EngineError);
    }

    SECTION("a swept name that is not a strategy parameter is rejected") {
        REQUIRE_THROWS_AS(run_sweep(sweep_request(path, json::array({
                              {{"name", "not_a_param"}, {"values", json::array({1, 2})}},
                          }))),
                          EngineError);
    }

    SECTION("more than two swept parameters is rejected") {
        REQUIRE_THROWS_AS(run_sweep(sweep_request(path, json::array({
                              {{"name", "fast_period"}, {"values", json::array({2, 3})}},
                              {{"name", "slow_period"}, {"values", json::array({8, 10})}},
                              {{"name", "fast_period"}, {"values", json::array({4, 5})}},
                          }))),
                          EngineError);
    }

    std::remove(path.c_str());
}
