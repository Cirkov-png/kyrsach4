import test from 'node:test'
import assert from 'node:assert/strict'
import { dailySeries } from '../src/dailySeries.ts'

test('calendar positions preserve missing dates and observed zero differs from null', () => {
  const days = [
    { date: '2026-01-01', count: 1, likes: '0', replies: null, reposts: null },
    { date: '2026-01-03', count: 2, likes: null, replies: null, reposts: null },
    { date: '2026-01-04', count: 1, likes: '12', replies: null, reposts: null },
  ]
  const original = JSON.stringify(days)
  const series = dailySeries(days, 'likes')
  assert.equal(series.calendarDays, 4)
  assert.deepEqual(series.rows.map(row => row.position), [0.125, 0.625, 0.875])
  assert.deepEqual(series.rows.map(row => row.value), [0n, null, 12n])
  assert.equal(series.available, 2)
  assert.equal(series.total, 12n)
  assert.equal(JSON.stringify(days), original)
})

test('large counters retain exact sums and finite plot ratios', () => {
  const series = dailySeries([
    { date: '2026-01-01', count: 1, likes: '9007199254740991000', replies: null, reposts: null },
    { date: '2026-01-02', count: 1, likes: '9007199254740991001', replies: null, reposts: null },
  ], 'likes')
  assert.equal(series.total, 18014398509481982001n)
  assert.equal(series.max, 9007199254740991001n)
  assert.ok(series.rows.every(row => Number.isFinite(row.ratio) && row.ratio <= 1))
})

test('empty, unavailable and single-date reports have explicit states', () => {
  assert.equal(dailySeries([], 'posts').available, 0)
  const one = [{ date: '2026-01-01', count: 0, likes: null, replies: null, reposts: null }]
  assert.equal(dailySeries(one, 'likes').max, null)
  assert.equal(dailySeries(one, 'posts').max, 0n)
  assert.equal(dailySeries(one, 'posts').rows[0].position, 0.5)
})

test('a small positive value is not quantized to an observed zero', () => {
  const series = dailySeries([
    { date: '2026-01-01', count: 1, likes: '1', replies: null, reposts: null },
    { date: '2026-01-02', count: 1, likes: '10000000', replies: null, reposts: null },
  ], 'likes')
  assert.equal(series.rows[0].value, 1n)
  assert.equal(series.rows[0].ratio, 0.0000001)
})
