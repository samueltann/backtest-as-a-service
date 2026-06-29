#pragma once

#include <cstddef>
#include <map>
#include <optional>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

#include "bt/date.hpp"
#include "bt/events.hpp"

namespace bt {

struct EngineError : std::runtime_error {
    using std::runtime_error::runtime_error;
};

// Loads one symbol's bars from a CSV (Date,Open,High,Low,Close,Volume), filtered
// to [start_date, end_date], sorted chronologically, with bar.symbol stamped.
// Throws EngineError on I/O errors, malformed rows, or an empty range.
std::vector<Bar> load_csv(const std::string& csv_path,
                          const std::string& symbol,
                          const Date& start_date,
                          const Date& end_date);

// Loads an entire universe of (symbol, csv_path) pairs into a symbol-keyed map of
// chronological bars, each filtered to [start_date, end_date]. Throws on an empty
// universe, a duplicate symbol, or any per-file load error. Exposed so a caller
// (e.g. a parameter sweep) can pay the file-read/parse cost once and replay the
// same bars across many runs.
std::map<std::string, std::vector<Bar>> load_universe(
    const std::vector<std::pair<std::string, std::string>>& symbol_files,
    const Date& start_date,
    const Date& end_date);

// Streams time slices chronologically across a universe of symbols. Each step
// emits every symbol's bar that shares the next date (the ascending union of all
// symbols' dates). Strategies receive slices one at a time and can never see past
// the current date — the engine's structural guard against lookahead bias.
class MultiCsvDataHandler {
public:
    // symbol_files: (symbol, csv_path) pairs. Order is irrelevant; bars are keyed
    // by symbol internally.
    MultiCsvDataHandler(const std::vector<std::pair<std::string, std::string>>& symbol_files,
                        const Date& start_date,
                        const Date& end_date);

    // Builds the handler over already-loaded bars (each series assumed sorted
    // ascending). Lets a parameter sweep build the handler once and reuse it
    // across cells (via reset()) without re-reading or re-parsing CSVs.
    explicit MultiCsvDataHandler(std::map<std::string, std::vector<Bar>> series);

    // Returns the next slice and advances, or nullopt when all series are exhausted.
    std::optional<TimeSlice> next_slice();

    // Rewinds every cursor to the start so the same loaded bars can be streamed
    // again — used by the parameter sweep to replay one universe across many runs.
    void reset();

    std::size_t total_dates() const { return dates_.size(); }

private:
    std::map<std::string, std::vector<Bar>> series_;  // symbol -> chronological bars
    std::map<std::string, std::size_t> cursor_;       // symbol -> next index in series_
    std::vector<Date> dates_;                         // sorted unique union of all dates
    std::size_t date_cursor_ = 0;
};

}  // namespace bt
