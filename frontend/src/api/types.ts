// Mirrors the backend DTOs (JobDtos.java) and the engine's results document.

export type JobStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'

export interface StrategyParam {
  name: string
  label: string
  type: 'int' | 'number'
  default: number
  min: number
  max: number
}

export interface Strategy {
  id: string
  name: string
  description: string
  // Universe-size bounds declared by the engine catalog. Optional for
  // forward-compat; absent means single-symbol (treated as 1/1).
  min_symbols?: number
  max_symbols?: number
  params: StrategyParam[]
}

export interface Ticker {
  symbol: string
  minDate: string
  maxDate: string
  barCount: number
}

export interface Metrics {
  total_return: number
  cagr: number
  sharpe: number
  sortino: number
  max_drawdown: number
  max_drawdown_days: number
  win_rate: number
  profit_factor: number
  num_trades: number
  final_equity: number
}

export interface Trade {
  symbol: string
  entry_date: string
  exit_date: string
  quantity: number
  entry_price: number
  exit_price: number
  pnl: number
  return_pct: number
}

export interface BacktestResults {
  symbols: string[]
  strategy: { id: string; params: Record<string, number> }
  // Effective fraction the engine used (explicit or auto-derived). Absent on
  // results stored before the engine echoed it.
  position_fraction?: number
  metrics: Metrics
  equity_curve: [string, number][]
  trades: Trade[]
}

export interface MetricsSummary {
  totalReturn: number
  cagr: number
  sharpe: number
  sortino: number
  maxDrawdown: number
  maxDrawdownDays: number
  winRate: number
  profitFactor: number
  numTrades: number
  finalEquity: number
}

export interface JobSummary {
  id: string
  strategyId: string
  params: Record<string, number>
  symbols: string[]
  startDate: string
  endDate: string
  status: JobStatus
  errorMessage: string | null
  createdAt: string
  metrics: MetricsSummary | null
}

export interface JobDetail {
  id: string
  strategyId: string
  params: Record<string, number>
  symbols: string[]
  startDate: string
  endDate: string
  initialCapital: number
  commissionBps: number
  slippageBps: number
  positionFraction: number | null
  status: JobStatus
  errorMessage: string | null
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  results: BacktestResults | null
}

export interface JobPage {
  content: JobSummary[]
  page: { totalElements: number; totalPages: number; number: number; size: number }
}

export interface BacktestRequest {
  strategyId: string
  params: Record<string, number>
  symbols: string[]
  startDate: string
  endDate: string
  initialCapital: number
  commissionBps: number
  slippageBps: number
  // Omit for auto sizing: the engine splits equity equally across the
  // strategy's concurrent positions.
  positionFraction?: number
}

// --- Parameter sweep (1-2 params explored around the selected values) ---------

export interface SweepAxis {
  name: string
  values: number[]
}

export interface SweepCell {
  params: Record<string, number>
  // Exactly one of metrics / error is present (an invalid combination — e.g.
  // fast_period >= slow_period — fails only its own cell).
  metrics?: Metrics
  error?: string
}

export interface SweepGrid {
  strategy_id: string
  base_params: Record<string, number>
  symbols: string[]
  axes: SweepAxis[]
  cells: SweepCell[]
}

export interface SweepDetail {
  id: string
  strategyId: string
  params: Record<string, number>
  symbols: string[]
  startDate: string
  endDate: string
  initialCapital: number
  commissionBps: number
  slippageBps: number
  positionFraction: number | null
  sweepParams: string[]
  status: JobStatus
  errorMessage: string | null
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  grid: SweepGrid | null
}

export interface SweepRequest {
  strategyId: string
  params: Record<string, number>
  symbols: string[]
  startDate: string
  endDate: string
  initialCapital: number
  commissionBps: number
  slippageBps: number
  // Omit for auto sizing (see BacktestRequest).
  positionFraction?: number
  sweepParams: string[]
  points?: number
  width?: number
}

export interface AuthResult {
  token: string
  email: string
}
