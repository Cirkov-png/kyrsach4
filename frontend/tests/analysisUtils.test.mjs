import test from 'node:test'
import assert from 'node:assert/strict'
import { csvCell, datePeriod, reportCsv, exactCount } from '../src/analysisUtils.ts'

test('calendar periods use inclusive selected dates and exclusive UTC upper bound', () => {
  assert.deepEqual(datePeriod('2026-03-28', '2026-03-29'), {
    from: '2026-03-28T00:00:00.000Z', to: '2026-03-30T00:00:00.000Z',
  })
  assert.deepEqual(datePeriod('', ''), { from: null, to: null })
  assert.throws(() => datePeriod('2026-04-03', '2026-04-02'))
  assert.throws(() => datePeriod('2026-02-30', ''))
})

test('CSV protects formula cells, quotes, delimiters and embedded lines', () => {
  assert.equal(csvCell(' =HYPERLINK("bad")'), '"\' =HYPERLINK(""bad"")"')
  assert.equal(csvCell('\t+cmd'), '"\'\t+cmd"')
  assert.equal(csvCell('@SUM(1)'), '"\'@SUM(1)"')
  assert.equal(csvCell('one,two\nthree'), '"one,two\nthree"')
  assert.equal(csvCell(null), '""')
  assert.equal(csvCell(0), '"0"')
  assert.equal(csvCell(-0.4), '"-0.4"')
})

test('daily metric totals retain integer precision beyond Number.MAX_SAFE_INTEGER', () => {
  assert.equal(exactCount('9007199254740993').replace(/\s/g, ''), '9007199254740993')
  assert.equal(exactCount(null), 'Нет данных')
})

test('CSV retains provenance, warnings, unavailable values and exact totals', () => {
  const job = { id: 'id', sourceName: '=profile', platform: 'archive', datasetKind: 'synthetic', partial: true,
    createdAt: '2026-01-02T00:00:00Z', from: null, to: null, maxClusters: 5,
    result: { schemaVersion: 1, algorithmVersion: '1.0',
      sample: { count: 1, textCount: 1, from: '2026-01-01T10:00:00Z', to: '2026-01-01T10:00:00Z', synthetic: true, partial: true },
      overview: { averageTextLength: 12, medianTextLength: 12, postsPerDay: 1,
        metrics: { likes: { total: '9007199254740991', available: 1, mean: 9007199254740991 },
          replies: { total: '0', available: 0, mean: null }, reposts: { total: '0', available: 1, mean: 0 } } },
      activity: [{ date: '2026-01-01', count: 1, likes: 0, replies: null, reposts: 0 }],
      correlations: [], clusters: { status: 'insufficient_data', items: [], selectedK: null, silhouette: null },
      warnings: ['Недостаточно данных.'] } }
  const csv = reportCsv(job)
  assert.ok(csv.includes('"\'=profile"'))
  assert.ok(csv.includes('"9007199254740991"'))
  assert.ok(csv.includes('"2026-01-01","1","0","","0"'))
  assert.ok(csv.includes('"Недостаточно данных."'))
  assert.ok(csv.includes('"synthetic"'))
})
