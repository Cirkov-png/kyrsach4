import test from 'node:test'
import assert from 'node:assert/strict'
import { coverageLabel, overviewStep, requestedPeriod } from '../src/researchState.ts'

test('one next step follows consent, presence of sources and available posts', () => {
  assert.equal(overviewStep(false, 0, false).href, '#consents')
  assert.equal(overviewStep(false, 1, true).href, '#consents')
  assert.equal(overviewStep(true, 0, false).label, 'Добавить источник')
  assert.equal(overviewStep(true, 1, false).label, 'Открыть источники')
  assert.equal(overviewStep(true, 1, true).href, '#analyses')
})

test('legacy false or missing flag never means a complete corpus', () => {
  assert.equal(coverageLabel(true), 'Неполная выборка')
  assert.equal(coverageLabel(false), 'Полнота источника неизвестна')
  assert.equal(coverageLabel(undefined), 'Полнота источника неизвестна')
})

test('history retains exclusive UTC upper bound and unbounded endpoints', () => {
  assert.equal(requestedPeriod(null, null), 'Весь доступный период')
  assert.match(requestedPeriod('2026-01-03T00:00:00Z', '2026-01-20T00:00:00Z'), /03\.01\.2026 00:00 ≤ t < 20\.01\.2026 00:00 UTC/)
  assert.match(requestedPeriod(null, '2026-01-20T12:15:00Z'), /t < 20\.01\.2026 12:15 UTC/)
  assert.match(requestedPeriod('2026-01-03T00:00:00Z', null), /≤ t UTC/)
})
