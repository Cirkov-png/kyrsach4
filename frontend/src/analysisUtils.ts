import type { AnalysisJob } from './analysisApi'
import { coverageLabel } from './researchState.ts'

export function datePeriod(fromDate: string, toDate: string) {
  function parse(value: string) {
    const date = new Date(`${value}T00:00:00.000Z`)
    if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || !Number.isFinite(date.valueOf()) || date.toISOString().slice(0, 10) !== value) {
      throw new Error('Проверьте даты периода.')
    }
    return date
  }
  const from = fromDate ? parse(fromDate) : null
  const to = toDate ? parse(toDate) : null
  if (from && to && from > to) throw new Error('Начало периода не может быть позже окончания.')
  if (to) to.setUTCDate(to.getUTCDate() + 1)
  return { from: from?.toISOString() ?? null, to: to?.toISOString() ?? null }
}

export function csvCell(value: unknown): string {
  let text = value === null || value === undefined ? '' : String(value)
  if (typeof value === 'string' && /^[\s\u0000-\u001f]*[=+\-@]/.test(text)) text = `'${text}`
  return `"${text.replaceAll('"', '""')}"`
}

// Every exported section comes from the same authorized saved job; null stays unavailable.
export function reportCsv(job: AnalysisJob): string {
  const result = job.result
  if (!result) throw new Error('Отчёт ещё не готов.')
  const rows: unknown[][] = [
    ['Отчёт', job.id], ['Источник', job.sourceName], ['Платформа', job.platform],
    ['Тип данных', job.datasetKind], ['Неполная выборка', result.sample.partial],
    ['coverage', result.sample.partial ? 'PARTIAL' : 'UNKNOWN'], ['Полнота источника', coverageLabel(result.sample.partial)],
    ['Охват', 'Отсутствие отметки partial не подтверждает полный охват источника.'],
    ['Создан', job.createdAt], ['Период с (UTC, включительно)', job.from], ['Период до (UTC, исключительно)', job.to],
    ['Алгоритм', result.algorithmVersion], ['Версия схемы', result.schemaVersion],
    ['Публикации', result.sample.count], ['Публикации с текстом', result.sample.textCount],
    ['Первая публикация', result.sample.from], ['Последняя публикация', result.sample.to],
    ['Средняя длина текста', result.overview.averageTextLength], ['Медианная длина текста', result.overview.medianTextLength],
    ['Публикаций в день', result.overview.postsPerDay], [], ['Показатель', 'Сумма', 'Доступно', 'Среднее'],
    ...Object.entries(result.overview.metrics).map(([metric, value]) => [metric, value.total, value.available, value.mean]),
    [], ['Дата публикации UTC', 'Публикации', 'Нравится накоплено', 'Ответы накоплено', 'Репосты накоплено'],
    ...result.activity.map((day) => [day.date, day.count, day.likes, day.replies, day.reposts]),
    [], ['Признак', 'Метрика', 'Наблюдения', 'rho Спирмена', 'p', 'q BH', 'Значимо'],
    ...result.correlations.map((item) => [item.feature, item.metric, item.n, item.rho, item.pValue, item.qValue, item.significant]),
    [], ['Тематические группы', result.clusters.status], ['Число групп', result.clusters.selectedK],
    ['Силуэт', result.clusters.silhouette], ['Лимит групп', job.maxClusters],
    ['Группа', 'Публикации', 'Термины', 'Среднее число Нравится'],
    ...result.clusters.items.map((item) => [item.index, item.size, item.terms.join('; '), item.averageLikes]),
    [], ['Предупреждения'], ...result.warnings.map((warning) => [warning]),
    ['Ограничение', 'Связь не означает причинность. Искусственные данные служат только для технической проверки.'],
  ]
  return '\uFEFF' + rows.map((row) => row.map(csvCell).join(',')).join('\r\n')
}

export function downloadFile(name: string, contents: string, type: string) {
  const url = URL.createObjectURL(new Blob([contents], { type }))
  const link = document.createElement('a')
  link.href = url
  link.download = name
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

const decimal = new Intl.NumberFormat('ru', { maximumFractionDigits: 3 })
const utc = new Intl.DateTimeFormat('ru', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })
export function number(value: number | null) { return value === null ? 'Нет данных' : decimal.format(value) }
export function exactCount(value: string | null) { return value === null ? 'Нет данных' : new Intl.NumberFormat('ru').format(BigInt(value)) }
export function utcDate(value: string | null) { return value ? utc.format(new Date(value)) : 'Все даты' }
