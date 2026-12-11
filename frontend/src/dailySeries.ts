import type { ActivityDay, Metric } from './analysisApi'

export type DailyMode = 'posts' | Metric

// Position by calendar date, not by array index. Missing dates stay gaps;
// null counters stay unavailable. BigInt preserves exported integer totals.
export function dailySeries(days: ActivityDay[], mode: DailyMode) {
  const sorted = [...days].sort((a, b) => a.date.localeCompare(b.date))
  const timestamp = (date: string) => Date.parse(`${date}T00:00:00Z`)
  const start = sorted.length ? timestamp(sorted[0].date) : 0
  const end = sorted.length ? timestamp(sorted[sorted.length - 1].date) : start
  const calendarDays = sorted.length ? Math.round((end - start) / 86_400_000) + 1 : 0
  const values = sorted.map(day => mode === 'posts' ? BigInt(day.count) : day[mode] === null ? null : BigInt(day[mode]))
  const present = values.filter((value): value is bigint => value !== null)
  const max = present.length ? present.reduce((a, b) => a > b ? a : b) : null
  const scale = max !== null && max > 0n ? max : 1n
  return {
    calendarDays,
    available: present.length,
    max,
    total: present.reduce((sum, value) => sum + value, 0n),
    rows: sorted.map((day, i) => ({
      day,
      value: values[i],
      position: ((timestamp(day.date) - start) / 86_400_000 + 0.5) / calendarDays,
      // Only plotting uses floating point; exact counts remain BigInt above.
      // Contract-bounded counters fit a finite Number, including daily sums.
      ratio: values[i] === null ? 0 : Number(values[i]) / Number(scale),
    })),
  }
}
