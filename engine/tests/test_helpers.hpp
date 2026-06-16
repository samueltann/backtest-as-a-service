#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <string>
#include <utility>
#include <vector>

namespace bt::test {

// (date, (open, close)); high/low are derived from open/close.
using BarSpec = std::pair<std::string, std::pair<double, double>>;

// Writes a CSV of daily bars to a temp file and returns its path.
inline std::string write_csv(const std::string& name, const std::vector<BarSpec>& bars) {
    auto path = (std::filesystem::temp_directory_path() / name).string();
    std::ofstream out(path);
    out << "Date,Open,High,Low,Close,Volume\n";
    for (const auto& [date, prices] : bars) {
        auto [open, close] = prices;
        out << date << ',' << open << ',' << std::max(open, close) << ','
            << std::min(open, close) << ',' << close << ",1000\n";
    }
    return path;
}

// Builds contiguous daily bars 2024-01-01.. with open == close == each given close.
inline std::vector<BarSpec> from_closes(const std::vector<double>& closes) {
    std::vector<BarSpec> bars;
    for (std::size_t i = 0; i < closes.size(); ++i) {
        char date[11];
        std::snprintf(date, sizeof date, "2024-01-%02zu", i + 1);
        bars.push_back({date, {closes[i], closes[i]}});
    }
    return bars;
}

}  // namespace bt::test
