#include "bt/engine.hpp"

#include <cstddef>
#include <string>
#include <vector>

#include "bt/data_handler.hpp"

namespace bt {

using nlohmann::json;

namespace {

// One swept parameter and the explicit values to try for it. The backend computes
// these value lists (centered on the user's selection, clamped to catalog bounds);
// the engine stays general and just runs their cartesian product.
struct Axis {
    std::string name;
    std::vector<json> values;
};

constexpr std::size_t kMaxCells = 225;

}  // namespace

json run_sweep(const json& request) {
    Config base = Config::from_json(request);  // ignores the extra "sweep" key

    if (!request.contains("sweep") || !request.at("sweep").is_object())
        throw EngineError("sweep request must contain a \"sweep\" object");
    const json& sweep = request.at("sweep");
    if (!sweep.contains("params") || !sweep.at("params").is_array() || sweep.at("params").empty())
        throw EngineError("sweep.params must be a non-empty array");

    std::vector<Axis> axes;
    for (const json& p : sweep.at("params")) {
        Axis axis;
        axis.name = p.at("name").get<std::string>();
        if (!p.contains("values") || !p.at("values").is_array() || p.at("values").empty())
            throw EngineError("sweep parameter " + axis.name + " must have a non-empty values array");
        if (!base.strategy_params.contains(axis.name))
            throw EngineError("sweep parameter is not a parameter of this strategy: " + axis.name);
        for (const json& v : p.at("values")) axis.values.push_back(v);
        axes.push_back(std::move(axis));
    }
    if (axes.size() > 2) throw EngineError("sweep supports at most 2 parameters");

    std::size_t total = 1;
    for (const Axis& a : axes) total *= a.values.size();
    if (total > kMaxCells)
        throw EngineError("sweep grid too large (" + std::to_string(total) + " cells, max " +
                          std::to_string(kMaxCells) + ")");

    // Load the universe once and build the handler once; each cell replays the
    // same parsed bars via run_backtest's reset (no re-reading CSVs).
    MultiCsvDataHandler data(load_universe(base.universe, base.start_date, base.end_date));

    // Cartesian product over 1 or 2 axes, axis 0 varying fastest (mixed radix).
    json cells = json::array();
    std::vector<std::size_t> idx(axes.size(), 0);
    for (std::size_t n = 0; n < total; ++n) {
        Config cell = base;
        json coords = json::object();
        for (std::size_t d = 0; d < axes.size(); ++d) {
            const json& value = axes[d].values[idx[d]];
            cell.strategy_params[axes[d].name] = value;
            coords[axes[d].name] = value;
        }

        json entry = json::object();
        entry["params"] = coords;
        try {
            entry["metrics"] = run_backtest(cell, data).at("metrics");
        } catch (const std::exception& e) {
            entry["error"] = e.what();  // e.g. an invalid combo like fast_period >= slow_period
        }
        cells.push_back(std::move(entry));

        for (std::size_t d = 0; d < axes.size(); ++d) {
            if (++idx[d] < axes[d].values.size()) break;
            idx[d] = 0;
        }
    }

    json axes_json = json::array();
    for (const Axis& a : axes) axes_json.push_back({{"name", a.name}, {"values", a.values}});

    json symbols = json::array();
    for (const auto& [symbol, file] : base.universe) {
        (void)file;
        symbols.push_back(symbol);
    }

    return json{{"strategy_id", base.strategy_id},
                {"base_params", base.strategy_params},
                {"symbols", symbols},
                {"axes", axes_json},
                {"cells", cells}};
}

}  // namespace bt
