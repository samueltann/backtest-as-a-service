import { Fragment, useMemo, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { useMutation, useQuery } from '@tanstack/react-query'
import {
  CartesianGrid,
  Line,
  LineChart,
  ReferenceLine,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { api } from '../api/client'
import StatusBadge from '../components/StatusBadge'
import type { SweepCell, SweepDetail } from '../api/types'
import { money, num, pct } from '../format'

type MetricKey = 'total_return' | 'cagr' | 'sharpe' | 'max_drawdown'

interface MetricDef {
  key: MetricKey
  label: string
  better: 'high' | 'low'
  fmt: (v: number) => string
  short: (v: number) => string
}

// Metrics offered for coloring the grid. "Total return" (PnL) is the default;
// max drawdown is the one where lower is better, so its color scale inverts.
const METRICS: MetricDef[] = [
  { key: 'total_return', label: 'Total return', better: 'high', fmt: (v) => pct(v), short: (v) => `${Math.round(v * 100)}%` },
  { key: 'cagr', label: 'CAGR', better: 'high', fmt: (v) => pct(v), short: (v) => `${Math.round(v * 100)}%` },
  { key: 'sharpe', label: 'Sharpe', better: 'high', fmt: (v) => num(v), short: (v) => v.toFixed(1) },
  { key: 'max_drawdown', label: 'Max drawdown', better: 'low', fmt: (v) => pct(v), short: (v) => `${Math.round(v * 100)}%` },
]

export default function SweepResultPage() {
  const { id } = useParams<{ id: string }>()
  const navigate = useNavigate()
  const [metricKey, setMetricKey] = useState<MetricKey>('total_return')
  const metric = METRICS.find((m) => m.key === metricKey)!

  const { data: sweep, error } = useQuery({
    queryKey: ['sweep', id],
    queryFn: () => api.sweep(id!),
    refetchInterval: (query) => {
      const status = query.state.data?.status
      return status === 'QUEUED' || status === 'RUNNING' ? 1000 : false
    },
  })

  // Drilling into a cell runs that exact parameter combination as a full backtest
  // (base params overridden by the cell's swept values) and opens the results page.
  const drill = useMutation({
    mutationFn: (cell: SweepCell) =>
      api.submitBacktest({
        strategyId: sweep!.strategyId,
        params: { ...sweep!.grid!.base_params, ...cell.params },
        symbols: sweep!.symbols,
        startDate: sweep!.startDate,
        endDate: sweep!.endDate,
        initialCapital: sweep!.initialCapital,
        commissionBps: sweep!.commissionBps,
        slippageBps: sweep!.slippageBps,
        // An auto-sized sweep (null) drills into an auto-sized backtest, which
        // re-resolves to the same fraction for the same params.
        positionFraction: sweep!.positionFraction ?? undefined,
      }),
    onSuccess: (job) => navigate(`/backtests/${job.id}`),
  })

  if (error) return <p className="text-rose-400">{(error as Error).message}</p>
  if (!sweep) return <p className="text-slate-400">Loading…</p>

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-xl font-semibold text-white">
            Explore {sweep.strategyId}{' '}
            <span className="text-slate-500">on</span>{' '}
            <span className="font-mono">{sweep.symbols.join(', ')}</span>
          </h1>
          <p className="mt-1 text-sm text-slate-400">
            {sweep.startDate} → {sweep.endDate} · {money(sweep.initialCapital)} · sweeping{' '}
            <span className="font-mono text-slate-300">{sweep.sweepParams.join(' × ')}</span>
          </p>
        </div>
        <StatusBadge status={sweep.status} />
      </div>

      {sweep.status === 'FAILED' && (
        <div className="rounded-xl border border-rose-900 bg-rose-500/5 p-4 text-sm text-rose-300">
          {sweep.errorMessage}
        </div>
      )}

      {(sweep.status === 'QUEUED' || sweep.status === 'RUNNING') && (
        <div className="rounded-xl border border-slate-800 bg-slate-900 p-10 text-center text-slate-400">
          Running the sweep on the engine…
        </div>
      )}

      {sweep.status === 'COMPLETED' && sweep.grid && (
        <SweepGrid
          sweep={sweep}
          metric={metric}
          metricKey={metricKey}
          onMetricChange={setMetricKey}
          onPick={(cell) => drill.mutate(cell)}
          drilling={drill.isPending}
        />
      )}

      <Link to="/new" className="inline-block text-sm text-slate-400 hover:text-emerald-400">
        ← Back to new backtest
      </Link>
    </div>
  )
}

function SweepGrid({
  sweep,
  metric,
  metricKey,
  onMetricChange,
  onPick,
  drilling,
}: {
  sweep: SweepDetail
  metric: MetricDef
  metricKey: MetricKey
  onMetricChange: (k: MetricKey) => void
  onPick: (cell: SweepCell) => void
  drilling: boolean
}) {
  const grid = sweep.grid!
  const axes = grid.axes

  // Key a cell by its swept-param coordinates (axis order), matching the lookups
  // built from the axis value lists below.
  const keyOf = (params: Record<string, number>) => axes.map((a) => String(params[a.name])).join('|')
  const byKey = useMemo(() => {
    const map = new Map<string, SweepCell>()
    for (const cell of grid.cells) map.set(keyOf(cell.params), cell)
    return map
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [grid])

  const valueOf = (cell: SweepCell) => cell.metrics?.[metric.key]

  // Color scale over the valid cells for the selected metric.
  const { lo, hi, hasRange } = useMemo(() => {
    const vals = grid.cells.map(valueOf).filter((v): v is number => v != null)
    return { lo: Math.min(...vals), hi: Math.max(...vals), hasRange: vals.length > 0 }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [grid, metricKey])

  const norm = (v: number) =>
    hi === lo ? 0.5 : metric.better === 'high' ? (v - lo) / (hi - lo) : (hi - v) / (hi - lo)
  const colorFor = (v: number) => `hsl(${Math.round(norm(v) * 140)}, 60%, 42%)`

  const best = useMemo(() => {
    let chosen: SweepCell | null = null
    for (const cell of grid.cells) {
      const v = valueOf(cell)
      if (v == null) continue
      const bv = chosen ? valueOf(chosen)! : null
      if (bv == null || (metric.better === 'high' ? v > bv : v < bv)) chosen = cell
    }
    return chosen
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [grid, metricKey])

  const baseKey = keyOf(grid.base_params)

  const tooltip = (cell: SweepCell) => {
    const coords = axes.map((a) => `${a.name}=${cell.params[a.name]}`).join(', ')
    if (cell.error) return `${coords}\n${cell.error}`
    const v = valueOf(cell)!
    const pnl = cell.metrics!.final_equity - sweep.initialCapital
    return `${coords}\n${metric.label}: ${metric.fmt(v)}\nPnL: ${money(pnl)}  ·  ${cell.metrics!.num_trades} trades\nClick to run this backtest`
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <span className="text-sm text-slate-400">Color by</span>
          <select
            value={metricKey}
            onChange={(e) => onMetricChange(e.target.value as MetricKey)}
            className="rounded-md border border-slate-700 bg-slate-950 px-3 py-1.5 text-sm focus:border-emerald-500 focus:outline-none"
          >
            {METRICS.map((m) => (
              <option key={m.key} value={m.key}>
                {m.label}
              </option>
            ))}
          </select>
          {drilling && <span className="text-xs text-slate-500">running backtest…</span>}
        </div>
        {hasRange && (
          <div className="flex items-center gap-2 text-xs text-slate-500">
            <span>{metric.fmt(metric.better === 'high' ? lo : hi)}</span>
            <span
              className="h-2 w-28 rounded"
              style={{ background: 'linear-gradient(90deg, hsl(0,60%,42%), hsl(70,60%,42%), hsl(140,60%,42%))' }}
            />
            <span>{metric.fmt(metric.better === 'high' ? hi : lo)}</span>
          </div>
        )}
      </div>

      <div className="rounded-xl border border-slate-800 bg-slate-900 p-5">
        {axes.length === 2 ? (
          <Heatmap
            axes={axes}
            byKey={byKey}
            baseKey={baseKey}
            colorFor={colorFor}
            valueOf={valueOf}
            metric={metric}
            tooltip={tooltip}
            onPick={onPick}
            keyOf={keyOf}
          />
        ) : (
          <Line1D
            axis={axes[0]}
            byKey={byKey}
            base={grid.base_params[axes[0].name]}
            valueOf={valueOf}
            metric={metric}
            onPick={onPick}
          />
        )}
      </div>

      {best && (
        <p className="text-sm text-slate-400">
          Best {metric.label.toLowerCase()}:{' '}
          <button onClick={() => onPick(best)} className="font-mono text-emerald-400 hover:underline">
            {axes.map((a) => `${a.name}=${best.params[a.name]}`).join(', ')}
          </button>{' '}
          → <span className="text-white">{metric.fmt(valueOf(best)!)}</span>
          <span className="text-slate-600"> · white outline marks your selected values</span>
        </p>
      )}
    </div>
  )
}

function Heatmap({
  axes,
  byKey,
  baseKey,
  colorFor,
  valueOf,
  metric,
  tooltip,
  onPick,
  keyOf,
}: {
  axes: { name: string; values: number[] }[]
  byKey: Map<string, SweepCell>
  baseKey: string
  colorFor: (v: number) => string
  valueOf: (cell: SweepCell) => number | undefined
  metric: MetricDef
  tooltip: (cell: SweepCell) => string
  onPick: (cell: SweepCell) => void
  keyOf: (params: Record<string, number>) => string
}) {
  const [xAxis, yAxis] = axes
  const rows = [...yAxis.values].reverse() // higher Y at the top

  return (
    <div className="overflow-x-auto">
      <div className="mb-2 text-center text-xs text-slate-500">{xAxis.name} →</div>
      <div className="flex">
        <div className="mr-2 flex items-center">
          <span className="-rotate-180 text-xs text-slate-500 [writing-mode:vertical-rl]">
            {yAxis.name} →
          </span>
        </div>
        <div
          className="inline-grid gap-1"
          style={{ gridTemplateColumns: `auto repeat(${xAxis.values.length}, 2.75rem)` }}
        >
          <div />
          {xAxis.values.map((xv) => (
            <div key={`h-${xv}`} className="text-center text-[10px] text-slate-500">
              {xv}
            </div>
          ))}
          {rows.map((yv) => (
            <Fragment key={`r-${yv}`}>
              <div className="self-center pr-2 text-right text-[10px] text-slate-500">{yv}</div>
              {xAxis.values.map((xv) => {
                const cell = byKey.get(keyOf({ [xAxis.name]: xv, [yAxis.name]: yv } as Record<string, number>))
                const v = cell ? valueOf(cell) : undefined
                const selected = cell ? keyOf(cell.params) === baseKey : false
                if (!cell || v == null) {
                  return (
                    <div
                      key={`${xv}-${yv}`}
                      title={cell ? tooltip(cell) : undefined}
                      className={`flex h-11 items-center justify-center rounded bg-slate-800 text-[10px] text-slate-600 ${
                        selected ? 'ring-2 ring-white' : ''
                      }`}
                    >
                      {cell?.error ? '×' : ''}
                    </div>
                  )
                }
                return (
                  <button
                    key={`${xv}-${yv}`}
                    onClick={() => onPick(cell)}
                    title={tooltip(cell)}
                    style={{ backgroundColor: colorFor(v) }}
                    className={`flex h-11 items-center justify-center rounded text-[10px] font-medium text-white/90 transition hover:brightness-125 ${
                      selected ? 'ring-2 ring-white' : ''
                    }`}
                  >
                    {metric.short(v)}
                  </button>
                )
              })}
            </Fragment>
          ))}
        </div>
      </div>
    </div>
  )
}

function Line1D({
  axis,
  byKey,
  base,
  valueOf,
  metric,
  onPick,
}: {
  axis: { name: string; values: number[] }
  byKey: Map<string, SweepCell>
  base: number
  valueOf: (cell: SweepCell) => number | undefined
  metric: MetricDef
  onPick: (cell: SweepCell) => void
}) {
  const data = axis.values.map((v) => {
    const cell = byKey.get(String(v))
    return { x: v, y: cell ? valueOf(cell) ?? null : null }
  })

  return (
    <ResponsiveContainer width="100%" height={320}>
      <LineChart
        data={data}
        margin={{ top: 8, right: 16, bottom: 8, left: 8 }}
        onClick={(e) => {
          const x = (e as { activeLabel?: number | string })?.activeLabel
          if (x == null) return
          const cell = byKey.get(String(x))
          if (cell && cell.metrics) onPick(cell)
        }}
      >
        <CartesianGrid stroke="#1e293b" vertical={false} />
        <XAxis
          dataKey="x"
          type="number"
          domain={['dataMin', 'dataMax']}
          tick={{ fill: '#64748b', fontSize: 11 }}
          label={{ value: axis.name, position: 'insideBottom', offset: -4, fill: '#64748b', fontSize: 11 }}
        />
        <YAxis
          tick={{ fill: '#64748b', fontSize: 11 }}
          tickFormatter={(v: number) => metric.short(v)}
          width={56}
        />
        <Tooltip
          contentStyle={{ backgroundColor: '#0f172a', border: '1px solid #334155', borderRadius: 8, fontSize: 12 }}
          formatter={(value) => [metric.fmt(value as number), metric.label]}
          labelFormatter={(label) => `${axis.name} = ${label}`}
        />
        <ReferenceLine x={base} stroke="#fff" strokeDasharray="3 3" label={{ value: 'selected', fill: '#94a3b8', fontSize: 10, position: 'top' }} />
        <Line type="monotone" dataKey="y" stroke="#10b981" strokeWidth={1.75} dot={{ r: 3, fill: '#10b981' }} connectNulls />
      </LineChart>
    </ResponsiveContainer>
  )
}
