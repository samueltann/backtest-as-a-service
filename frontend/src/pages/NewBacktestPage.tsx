import { useEffect, useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { useMutation, useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import type { Strategy } from '../api/types'

/**
 * The form is generated from the strategy catalog the backend serves, which
 * itself comes from the C++ engine — adding a strategy to the engine makes it
 * appear here with the right parameter fields, no frontend changes needed.
 */
export default function NewBacktestPage() {
  const navigate = useNavigate()
  const strategies = useQuery({ queryKey: ['strategies'], queryFn: api.strategies })
  const tickers = useQuery({ queryKey: ['tickers'], queryFn: api.tickers })

  const [strategyId, setStrategyId] = useState('')
  const [params, setParams] = useState<Record<string, number>>({})
  const [symbols, setSymbols] = useState<string[]>(['AAPL'])
  const [startDate, setStartDate] = useState('2015-01-01')
  const [endDate, setEndDate] = useState('2024-12-31')
  const [initialCapital, setInitialCapital] = useState(100000)
  const [commissionBps, setCommissionBps] = useState(5)
  const [slippageBps, setSlippageBps] = useState(2)
  // Per-position size as % of equity; blank = Auto, which omits the field so
  // the engine splits equity equally across the strategy's concurrent positions.
  const [positionSizePct, setPositionSizePct] = useState('')
  // Up to two params to "explore": instead of one run, sweep a grid of values
  // centered on the chosen ones and chart how the result moves.
  const [exploreParams, setExploreParams] = useState<string[]>([])
  const [points, setPoints] = useState(9)
  const [width, setWidth] = useState(50) // % neighborhood around each value
  const [error, setError] = useState<string | null>(null)

  const selected: Strategy | undefined = strategies.data?.find((s) => s.id === strategyId)

  // The engine catalog declares each strategy's universe size; the form renders
  // a single dropdown for single-symbol strategies and a multi-select otherwise.
  const minSymbols = selected?.min_symbols ?? 1
  const maxSymbols = selected?.max_symbols ?? 1
  const isMulti = maxSymbols > 1
  const symbolCountValid = symbols.length >= minSymbols && symbols.length <= maxSymbols

  // Default the form to the first strategy and its default params.
  useEffect(() => {
    if (!strategyId && strategies.data?.length) {
      selectStrategy(strategies.data[0])
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [strategies.data])

  function selectStrategy(strategy: Strategy) {
    setStrategyId(strategy.id)
    setParams(Object.fromEntries(strategy.params.map((p) => [p.name, p.default])))
    setExploreParams([]) // a different strategy has different params to explore
    // Trim the selection to a single name when moving to a single-symbol
    // strategy; keep it when moving to a multi-symbol one.
    const max = strategy.max_symbols ?? 1
    if (max <= 1) {
      setSymbols((prev) => (prev.length ? [prev[0]] : ['AAPL']))
    }
  }

  // Toggle a param into the explore set (max two): one param draws a line, two
  // draws a heatmap of the metric across the neighborhood.
  function toggleExplore(name: string) {
    setExploreParams((prev) =>
      prev.includes(name)
        ? prev.filter((n) => n !== name)
        : prev.length < 2
          ? [...prev, name]
          : prev,
    )
  }

  function toggleSymbol(sym: string) {
    setSymbols((prev) =>
      prev.includes(sym)
        ? prev.filter((s) => s !== sym)
        : prev.length < maxSymbols
          ? [...prev, sym]
          : prev,
    )
  }

  // Percent in the form, fraction on the wire (same convention as sweep width);
  // undefined drops out of the JSON payload entirely.
  const positionFraction =
    positionSizePct.trim() === '' || Number.isNaN(Number(positionSizePct))
      ? undefined
      : Number(positionSizePct) / 100

  const submit = useMutation({
    mutationFn: () =>
      api.submitBacktest({
        strategyId,
        params,
        symbols,
        startDate,
        endDate,
        initialCapital,
        commissionBps,
        slippageBps,
        positionFraction,
      }),
    onSuccess: (job) => navigate(`/backtests/${job.id}`),
    onError: (err) => setError(err instanceof Error ? err.message : 'submission failed'),
  })

  const sweepSubmit = useMutation({
    mutationFn: () =>
      api.submitSweep({
        strategyId,
        params,
        symbols,
        startDate,
        endDate,
        initialCapital,
        commissionBps,
        slippageBps,
        positionFraction,
        sweepParams: exploreParams,
        points,
        width: width / 100,
      }),
    onSuccess: (sweep) => navigate(`/sweeps/${sweep.id}`),
    onError: (err) => setError(err instanceof Error ? err.message : 'sweep failed'),
  })

  function onSubmit(e: FormEvent) {
    e.preventDefault()
    setError(null)
    submit.mutate()
  }

  const inputClass =
    'w-full rounded-md border border-slate-700 bg-slate-950 px-3 py-2 text-sm focus:border-emerald-500 focus:outline-none'

  return (
    <div className="mx-auto max-w-2xl">
      <h1 className="mb-6 text-xl font-semibold text-white">New backtest</h1>
      <form onSubmit={onSubmit} className="space-y-6">
        <section className="rounded-xl border border-slate-800 bg-slate-900 p-5">
          <h2 className="mb-3 text-sm font-semibold uppercase tracking-wide text-slate-500">
            Strategy
          </h2>
          <div className="mb-4 grid gap-2 sm:grid-cols-2">
            {strategies.data?.map((s) => (
              <button
                type="button"
                key={s.id}
                onClick={() => selectStrategy(s)}
                className={`rounded-lg border p-3 text-left ${
                  strategyId === s.id
                    ? 'border-emerald-500 bg-emerald-500/5'
                    : 'border-slate-700 hover:border-slate-500'
                }`}
              >
                <div className="text-sm font-medium text-white">{s.name}</div>
                <div className="mt-1 text-xs leading-snug text-slate-400">{s.description}</div>
              </button>
            ))}
          </div>

          {selected && selected.params.length > 0 && (
            <>
              <p className="mb-3 text-xs text-slate-500">
                Toggle <span className="text-emerald-400">Explore</span> on 1–2 parameters to
                sweep a heatmap of results around your chosen values.
              </p>
              <div className="grid gap-4 sm:grid-cols-2">
                {selected.params.map((p) => {
                  const exploring = exploreParams.includes(p.name)
                  const atMax = !exploring && exploreParams.length >= 2
                  return (
                    <div key={p.name}>
                      <label className="mb-1 block text-sm text-slate-400">
                        {p.label}{' '}
                        <span className="text-xs text-slate-600">
                          ({p.min}–{p.max})
                        </span>
                      </label>
                      <div className="flex gap-2">
                        <input
                          type="number"
                          required
                          min={p.min}
                          max={p.max}
                          step={p.type === 'int' ? 1 : 0.1}
                          value={params[p.name] ?? p.default}
                          onChange={(e) =>
                            setParams({ ...params, [p.name]: Number(e.target.value) })
                          }
                          className={inputClass}
                        />
                        <button
                          type="button"
                          onClick={() => toggleExplore(p.name)}
                          disabled={atMax}
                          title={atMax ? 'Exploring two parameters already' : 'Explore this parameter'}
                          className={`shrink-0 rounded-md border px-2.5 text-xs font-medium ${
                            exploring
                              ? 'border-emerald-500 bg-emerald-500/10 text-emerald-300'
                              : 'border-slate-700 text-slate-400 hover:border-slate-500 disabled:cursor-not-allowed disabled:opacity-40'
                          }`}
                        >
                          {exploring ? '✓ Explore' : 'Explore'}
                        </button>
                      </div>
                    </div>
                  )
                })}
              </div>
            </>
          )}
        </section>

        <section className="rounded-xl border border-slate-800 bg-slate-900 p-5">
          <h2 className="mb-3 text-sm font-semibold uppercase tracking-wide text-slate-500">
            Market & period
          </h2>
          <div className="mb-4">
            <label className="mb-1 block text-sm text-slate-400">
              {isMulti ? 'Symbols' : 'Symbol'}
              {isMulti && (
                <span className="ml-1 text-xs text-slate-600">
                  (pick {minSymbols}–{maxSymbols} · {symbols.length} chosen)
                </span>
              )}
            </label>
            {isMulti ? (
              <div className="flex flex-wrap gap-2">
                {tickers.data?.map((t) => {
                  const checked = symbols.includes(t.symbol)
                  const atMax = symbols.length >= maxSymbols
                  return (
                    <button
                      type="button"
                      key={t.symbol}
                      disabled={!checked && atMax}
                      onClick={() => toggleSymbol(t.symbol)}
                      className={`rounded-md border px-3 py-1.5 text-sm transition-colors ${
                        checked
                          ? 'border-emerald-500 bg-emerald-500/10 text-white'
                          : 'border-slate-700 text-slate-400 hover:border-slate-500 disabled:cursor-not-allowed disabled:opacity-40'
                      }`}
                    >
                      {t.symbol}
                    </button>
                  )
                })}
              </div>
            ) : (
              <select
                value={symbols[0] ?? ''}
                onChange={(e) => setSymbols([e.target.value])}
                className={inputClass}
              >
                {tickers.data?.map((t) => (
                  <option key={t.symbol} value={t.symbol}>
                    {t.symbol}
                  </option>
                ))}
              </select>
            )}
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <label className="mb-1 block text-sm text-slate-400">Start date</label>
              <input type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} className={inputClass} />
            </div>
            <div>
              <label className="mb-1 block text-sm text-slate-400">End date</label>
              <input type="date" value={endDate} onChange={(e) => setEndDate(e.target.value)} className={inputClass} />
            </div>
          </div>
        </section>

        <section className="rounded-xl border border-slate-800 bg-slate-900 p-5">
          <h2 className="mb-3 text-sm font-semibold uppercase tracking-wide text-slate-500">
            Capital & costs
          </h2>
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <div>
              <label className="mb-1 block text-sm text-slate-400">Initial capital ($)</label>
              <input
                type="number"
                min={1000}
                step={1000}
                value={initialCapital}
                onChange={(e) => setInitialCapital(Number(e.target.value))}
                className={inputClass}
              />
            </div>
            <div>
              <label className="mb-1 block text-sm text-slate-400">Commission (bps)</label>
              <input
                type="number"
                min={0}
                max={100}
                step={0.5}
                value={commissionBps}
                onChange={(e) => setCommissionBps(Number(e.target.value))}
                className={inputClass}
              />
            </div>
            <div>
              <label className="mb-1 block text-sm text-slate-400">Slippage (bps)</label>
              <input
                type="number"
                min={0}
                max={100}
                step={0.5}
                value={slippageBps}
                onChange={(e) => setSlippageBps(Number(e.target.value))}
                className={inputClass}
              />
            </div>
            <div>
              <label className="mb-1 block text-sm text-slate-400">
                Position size (%) <span className="text-xs text-slate-600">(blank = equal weight)</span>
              </label>
              <input
                type="number"
                min={1}
                max={100}
                step={1}
                value={positionSizePct}
                onChange={(e) => setPositionSizePct(e.target.value)}
                placeholder="Auto"
                className={inputClass}
              />
            </div>
          </div>
        </section>

        {exploreParams.length > 0 && (
          <section className="rounded-xl border border-emerald-900/60 bg-emerald-500/5 p-5">
            <h2 className="mb-1 text-sm font-semibold uppercase tracking-wide text-emerald-500/80">
              Explore
            </h2>
            <p className="mb-3 text-xs text-slate-400">
              Sweeping{' '}
              <span className="font-mono text-slate-300">{exploreParams.join(' × ')}</span> around
              your selected values.
            </p>
            <div className="grid gap-4 sm:grid-cols-2">
              <div>
                <label className="mb-1 block text-sm text-slate-400">
                  Points per parameter <span className="text-xs text-slate-600">(2–25)</span>
                </label>
                <input
                  type="number"
                  min={2}
                  max={25}
                  step={1}
                  value={points}
                  onChange={(e) => setPoints(Number(e.target.value))}
                  className={inputClass}
                />
              </div>
              <div>
                <label className="mb-1 block text-sm text-slate-400">
                  Neighborhood width <span className="text-xs text-slate-600">(± % of value)</span>
                </label>
                <input
                  type="number"
                  min={5}
                  max={400}
                  step={5}
                  value={width}
                  onChange={(e) => setWidth(Number(e.target.value))}
                  className={inputClass}
                />
              </div>
            </div>
          </section>
        )}

        {error && <p className="text-sm text-rose-400">{error}</p>}
        {!symbolCountValid && (
          <p className="text-sm text-amber-400">
            {isMulti
              ? `Select between ${minSymbols} and ${maxSymbols} symbols.`
              : 'Select a symbol.'}
          </p>
        )}

        <div className="flex gap-3">
          <button
            type="submit"
            disabled={submit.isPending || !strategyId || !symbolCountValid}
            className="flex-1 rounded-md bg-emerald-600 py-2.5 text-sm font-medium text-white hover:bg-emerald-500 disabled:opacity-50"
          >
            {submit.isPending ? 'Submitting…' : 'Run backtest'}
          </button>
          <button
            type="button"
            onClick={() => {
              setError(null)
              sweepSubmit.mutate()
            }}
            disabled={
              sweepSubmit.isPending ||
              !strategyId ||
              !symbolCountValid ||
              exploreParams.length === 0
            }
            title={
              exploreParams.length === 0 ? 'Toggle Explore on 1–2 parameters first' : undefined
            }
            className="flex-1 rounded-md border border-emerald-600 py-2.5 text-sm font-medium text-emerald-300 hover:bg-emerald-600/10 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {sweepSubmit.isPending ? 'Exploring…' : 'Explore parameters'}
          </button>
        </div>
      </form>
    </div>
  )
}
