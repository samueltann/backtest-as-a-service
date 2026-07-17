# API reference

Base URL: `/api`. All request/response bodies are JSON. Errors use a consistent shape:

```json
{ "error": "human-readable message" }
```

Authenticated endpoints require `Authorization: Bearer <jwt>`. A missing/invalid token on a protected route returns `403`.

## Auth

### `POST /api/auth/register`
```json
{ "email": "you@example.com", "password": "min 8 chars" }
```
`200` → `{ "token": "...", "email": "..." }`. `409` if the email is taken, `400` on validation failure.

### `POST /api/auth/login`
Same body. `200` → `{ "token", "email" }`. `401` on bad credentials.

## Strategies & tickers (public)

### `GET /api/strategies`
Catalog sourced from the engine. Drives the UI form and server-side validation.
`min_symbols`/`max_symbols` declare the strategy's universe size (single-symbol
strategies are `1`/`1`; `xs_momentum` is `2`/`20`), so the form renders a single
dropdown or a multi-select and the backend rejects out-of-range universes.
```json
[{ "id": "sma_crossover", "name": "SMA Crossover", "description": "...",
   "min_symbols": 1, "max_symbols": 1,
   "params": [{ "name": "fast_period", "label": "Fast period", "type": "int",
                "default": 10, "min": 2, "max": 500 }, ...] }, ...]
```

### `GET /api/tickers`
```json
[{ "symbol": "AAPL", "minDate": "2011-06-13", "maxDate": "2026-06-12", "barCount": 3773 }, ...]
```

### `GET /api/tickers/{symbol}/bars?from=YYYY-MM-DD&to=YYYY-MM-DD`
Daily OHLCV in range. `from`/`to` optional.

## Backtests (auth required, scoped to the caller)

### `POST /api/backtests`
```json
{
  "strategyId": "sma_crossover",
  "params": { "fast_period": 10, "slow_period": 50 },
  "symbols": ["AAPL"],
  "startDate": "2015-01-01",
  "endDate": "2024-12-31",
  "initialCapital": 100000,
  "commissionBps": 5,
  "slippageBps": 2,
  "positionFraction": 0.95
}
```
`symbols` is the universe: one ticker for single-symbol strategies, several for
multi-symbol ones like `xs_momentum` (`["AAPL", "MSFT", "GOOGL"]`).

`positionFraction` (the share of current equity each position takes, in `(0, 1]`)
is optional — omit it (recommended) to size equal-weight automatically: the
engine divides a 0.95 equity budget across the strategy's maximum concurrent
positions (the universe size for basket strategies, `min(top_k, N)` for
`xs_momentum`). For a single-symbol run that resolves to the old 0.95 default.
An explicit `0` is rejected; auto is requested by omission.

`202 Accepted` → the job (status `QUEUED`). `400` on invalid params/dates, an
unknown symbol, or a universe size outside the strategy's `min_symbols`/`max_symbols`;
`429` if the queue is full.

### `GET /api/backtests/{id}`
The job. While `QUEUED`/`RUNNING`, `results` is `null` — poll until `status` is `COMPLETED` or `FAILED`.
```json
{
  "id": "uuid", "strategyId": "sma_crossover", "params": {...}, "symbols": ["AAPL"],
  "startDate": "...", "endDate": "...", "initialCapital": 100000,
  "status": "COMPLETED", "errorMessage": null,
  "createdAt": "...", "startedAt": "...", "finishedAt": "...",
  "results": {
    "symbols": ["AAPL"],
    "position_fraction": 0.95,
    "metrics": { "total_return": 2.84, "cagr": 0.144, "sharpe": 0.83, "sortino": 1.24,
                 "max_drawdown": 0.263, "max_drawdown_days": 514, "win_rate": 0.45,
                 "profit_factor": 2.96, "num_trades": 33, "final_equity": 384123.2 },
    "equity_curve": [["2015-01-02", 100000.0], ...],
    "trades": [{ "symbol": "AAPL", "entry_date": "...", "exit_date": "...", "quantity": 3041,
                 "entry_price": 31.5, "exit_price": 31.7, "pnl": 694.1, "return_pct": 0.0072 }, ...]
  }
}
```
`profit_factor` of `-1` encodes infinity (no losing trades). `404` if the id isn't yours or doesn't exist.

The job echoes the submitted `positionFraction` (`null` when it was omitted);
`results.position_fraction` is the *effective* fraction the engine used, whether
explicit or auto-derived. Results stored before this field existed lack it.

For multi-symbol jobs the `equity_curve` and `metrics` are portfolio-level (one combined series across the universe); each trade carries the `symbol` it was on, and `results.symbols` echoes the universe.

### `GET /api/backtests?page=0&size=20`
Paged summaries (newest first), each with headline metrics but not the full curve/trades.

### `DELETE /api/backtests/{id}`
`204`. `404` if not yours.

## Parameter sweeps (auth required, scoped to the caller)

### `POST /api/sweeps`
The `POST /api/backtests` body plus `sweepParams` (1–2 parameter names to
explore) and optional `points` / `width` knobs for grid resolution and span.
The backend expands each swept parameter into a value list centered on its
base value in `params`, clamped to the catalog's min/max; the expanded grid is
capped at 225 cells (`400` beyond that). `positionFraction` follows the same
optional semantics as backtests — when omitted, every cell auto-sizes, and a
swept `top_k` re-resolves the fraction per cell.
`202 Accepted` → the sweep (status `QUEUED`); same `400`/`429` rules as backtests.

### `GET /api/sweeps/{id}`
The sweep. While `QUEUED`/`RUNNING`, `grid` is `null` — poll until terminal.
`grid` carries `axes` (`[{name, values}]`) and `cells`
(`[{ "params": {...}, "metrics": {...} | "error": "..." }]`); an invalid
combination (e.g. `fast_period >= slow_period`) fails only its own cell.
`404` if the id isn't yours or doesn't exist.

## Market data (auth required)

### `POST /api/market-data/{symbol}/refresh`
Pulls 15y of daily OHLCV from Yahoo Finance, replaces the symbol's bars, invalidates the engine cache.
`200` → `{ "symbol": "KO", "bars": 3773 }`. `400` for an unknown symbol.
