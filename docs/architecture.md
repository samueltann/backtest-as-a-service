# Architecture

```
┌─────────────┐   REST/JSON (JWT)   ┌──────────────────────────────┐
│  React SPA   │ ◄────────────────► │       Spring Boot API         │
│  (Vite + TS) │   polling status    │                              │
└─────────────┘                     │  AuthController  ──► JWT      │
                                    │  BacktestController           │
                                    │  TickerController             │
                                    │  MarketDataController         │
                                    │        │                      │
                                    │  BacktestService              │
                                    │        │ enqueue              │
                                    │  ThreadPoolTaskExecutor       │
                                    │   (4 workers, queue cap 100)  │
                                    │        │ per job              │
                                    │  BacktestWorker ─ EngineRunner┼──► spawns
                                    └───────┬──────────────┬────────┘
                                            │              │
                                     ┌──────▼─────┐  ┌─────▼──────────────┐
                                     │ Postgres/H2 │  │  C++ Engine (proc) │
                                     │ users, jobs,│  │  config.json  ──►  │
                                     │ results,    │  │  event loop   ──►  │
                                     │ OHLCV bars  │  │  results.json      │
                                     └─────────────┘  └────────▲───────────┘
                                                               │ reads
                                                      ┌────────┴───────┐
                                                      │ CSV data cache │
                                                      │ (per symbol)   │
                                                      └────────────────┘
```

## Job lifecycle

1. `POST /api/backtests` — request is validated (Bean Validation for shape, the strategy catalog for params and universe size, the bars table for each symbol), persisted as a `BacktestJob` in state `QUEUED`, and handed to the executor. The response is `202` with the job id.
2. A worker picks it up: state → `RUNNING`, each symbol's CSV cache is exported from the DB if missing, a `config.json` (with the `symbols` universe) is written to a per-job work directory, and the engine binary is spawned with a 60 s hard timeout.
3. Engine exit 0: `results.json` is parsed; headline metrics land in `backtest_results` columns, the full document (equity curve + trades) in a CLOB/TEXT column; state → `COMPLETED`. Exit ≠ 0 or timeout: the engine's stderr JSON (`{"error": ...}`) becomes the job's `errorMessage`; state → `FAILED`.
4. The frontend polls `GET /api/backtests/{id}` (1 s) until the state is terminal. The work directory keeps the exact config for reproducibility.

On startup, jobs found `QUEUED`/`RUNNING` are marked `FAILED` ("server restarted") since the queue is in-memory.

## C++ engine (`engine/`)

Single-threaded event loop over a FIFO queue. Per time step, in order:

1. **Fills first** — orders queued on the previous bar fill at this bar's open (`SimulatedExecutionHandler::on_new_bar`), per symbol, with slippage applied against the trader and commission in bps of notional.
2. **MarketEvent** — the strategy sees the bar, or a time slice across the universe for multi-symbol runs, updates its indicators, and may emit a `SignalEvent` (Long/Exit, stamped with a symbol); the portfolio sizes it into an `OrderEvent` (fixed fraction of equity at the signal close, long-only); the execution handler queues it for that symbol's *next* bar. The fraction is `position_fraction` when the config gives one; otherwise it is auto-derived as `0.95 / max concurrent positions` reported by the strategy (universe size for baskets, `min(top_k, N)` for `xs_momentum`), so multi-symbol runs are equal-weight by default.
3. **Mark to market** — portfolio equity (cash + Σ position × close, carrying absent symbols at their last close) is recorded.

Components: `MultiCsvDataHandler` (date-merged universe slices, chronological), `Strategy` + factory (6 built-ins incl. the cross-sectional `xs_momentum`; classic strategies run one instance per symbol via a basket wrapper; parameter schemas and `min_symbols`/`max_symbols` exported via `--list-strategies`), `Portfolio` (cash/positions/equity curve/round-trip trade log tagged by symbol, affordability-clamped fills), `SimulatedExecutionHandler`, `MetricsCalculator` (portfolio-level CAGR by calendar time, annualized Sharpe/Sortino, max drawdown + duration, win rate, profit factor).

CLI contract: `backtest-engine --config <json> [--output <json>]`; errors go to stderr as `{"error": "..."}` with exit 1. The results document echoes the effective `position_fraction` the run used, whether explicit or auto-derived. Dependencies are vendored (nlohmann/json, Catch2) — a C++20 compiler and CMake are the only requirements.

## Backend (`backend/`)

Spring Boot 3.5 / Java 17, layered controller → service → repository (Spring Data JPA).

- `auth/` — register/login (BCrypt + HS256 JWT), `JwtAuthFilter` puts the verified user id in the security context. Strategies/tickers are public GETs; everything else requires a token.
- `backtest/` — job + result entities, the submission service (validation, persistence, enqueue, backpressure → 429), the worker, and per-user-scoped queries.
- `market/` — bars table seeded from `data/csv/` on first start; per-symbol CSV export cache for the engine; refresh endpoint pulling from Yahoo Finance.
- `engine/` — `EngineRunner` (ProcessBuilder, per-job workdir, timeout, stderr capture) and `--list-strategies` invocation.
- `strategy/` — caches the engine's catalog; validates submitted params and universe size (`min_symbols`/`max_symbols`) against it.

Profiles: default = H2 file DB (`backend/data/h2/`), `postgres` = Postgres via env vars (used by compose).

## Frontend (`frontend/`)

React 18 + TypeScript (Vite), TanStack Query for data fetching (conditional `refetchInterval` implements the polling), React Router with an auth guard, Tailwind for styling, Recharts for charts. The new-backtest form is rendered from the strategy catalog, so engine strategies appear automatically. Dev server proxies `/api` to :8080; in Docker, nginx does the same, so the API is always same-origin.

## Deployment

`docker compose up --build`: Postgres (healthchecked) → backend (multi-stage image: gcc builds the engine, Temurin builds the jar, both ship on a JRE base with the seed CSVs) → frontend (Node build, nginx serve + proxy) on :3000.
