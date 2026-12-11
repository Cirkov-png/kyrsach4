import { useEffect, useRef, useState } from 'react'
import { errorMessage, type ProtectedRequest } from './api'
import { analysesPath, metricLabels, type AnalysisJob, type Metric } from './analysisApi'
import { downloadFile, number, reportCsv, utcDate } from './analysisUtils'
import { CorrelationTable } from './ReportCharts'
import { DailyReport } from './DailyReport'
import { platformNames } from './sourceApi'
import { coverageLabel, requestedPeriod } from './researchState'
import './report-overview.css'

export function AnalysisReportView({ job, authorized }: { job: AnalysisJob; authorized: ProtectedRequest }) {
  const heading = useRef<HTMLHeadingElement>(null)
  const [exporting, setExporting] = useState(false)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  useEffect(() => { heading.current?.focus(); setError(''); setMessage('') }, [job.id])
  const report = job.result
  if (!report) return null

  async function exportReport(format: 'json' | 'csv') {
    setError(''); setMessage(''); setExporting(true)
    try {
      // Recheck ownership and availability before each download, including after deletion/revocation.
      if (format === 'json') {
        const saved = await authorized<unknown>(`${analysesPath}/${job.id}/export?format=json`)
        downloadFile(`report-${job.id}.json`, JSON.stringify(saved, null, 2), 'application/json;charset=utf-8')
      } else {
        const saved = await authorized<AnalysisJob>(`${analysesPath}/${job.id}`)
        if (saved.status !== 'COMPLETED' || !saved.result) throw new Error('not completed')
        downloadFile(`report-${job.id}.csv`, reportCsv(saved), 'text/csv;charset=utf-8')
      }
      setMessage(`Файл ${format.toUpperCase()} подготовлен.`)
    } catch (cause) { setError(errorMessage(cause)) }
    finally { setExporting(false) }
  }

  return <article className="saved-report report-a" aria-labelledby="report-title">
    <header className="report-heading">
      <div><h2 id="report-title" ref={heading} tabIndex={-1}>Отчёт · {job.sourceName}</h2><p>Сохранён {utcDate(job.finishedAt)} UTC</p></div>
      <div className="form-actions"><button className="button button-secondary" disabled={exporting} onClick={() => exportReport('json')}>Скачать JSON</button><button className="button button-secondary" disabled={exporting} onClick={() => exportReport('csv')}>Скачать CSV</button></div>
    </header>
    {error && <p className="notice notice-error" role="alert">{error}</p>}
    {(exporting || message) && <p className="source-meta" role="status">{exporting ? 'Готовим выгрузку…' : message}</p>}
    <div className="report-provenance">
      <span>{platformNames[job.platform]}</span><span>{report.sample.synthetic ? 'Искусственные данные' : 'Личные данные'}</span>
      <span>{coverageLabel(report.sample.partial)}</span>
      <span>{report.sample.count} публикаций · {report.sample.textCount} с текстом</span>
    </div>
    {report.sample.synthetic && <p className="notice">Это технический пример на искусственных данных. Он проверяет работу приложения и не служит основанием для научных выводов.</p>}
    <p className="notice">{report.sample.partial ? 'Источник содержит неполную выборку.' : 'Полнота истории источника не установлена. Отсутствие отметки о неполноте не подтверждает полный охват.'} Результаты описывают только полученные публикации.</p>
    <DailyReport key={job.id} days={report.activity} />
    <dl className="report-facts">
      <div><dt>Публикации в выборке (UTC)</dt><dd>{utcDate(report.sample.from)} — {utcDate(report.sample.to)}</dd></div>
      <div><dt>Запрошенный период [с; до), UTC</dt><dd>{requestedPeriod(job.from, job.to)}</dd></div>
      <div><dt>Средняя / медианная длина текста</dt><dd>{number(report.overview.averageTextLength)} / {number(report.overview.medianTextLength)} символов</dd></div>
      <div><dt>Среднее число публикаций в день</dt><dd>{number(report.overview.postsPerDay)}</dd></div>
    </dl>
    <section className="report-section" aria-labelledby="metrics-title"><h3 id="metrics-title">Показатели активности</h3>
      <p className="report-note">Нулевое значение — наблюдаемый ноль. Недоступные показатели не участвуют в среднем.</p>
      <div className="table-scroll" tabIndex={0} role="region" aria-label="Сводка показателей"><table><caption className="sr-only">Сумма, среднее и доступность показателей</caption><thead><tr><th scope="col">Показатель</th><th scope="col">Всего</th><th scope="col">Среднее</th><th scope="col">Доступно</th></tr></thead>
        <tbody>{(Object.keys(metricLabels) as Metric[]).map((metric) => {
          const value = report.overview.metrics[metric]
          return <tr key={metric}><th scope="row">{metricLabels[metric]}</th><td>{value.available ? new Intl.NumberFormat('ru').format(BigInt(value.total)) : 'Нет данных'}</td><td>{number(value.mean)}</td><td>{value.available} из {report.sample.count}</td></tr>
        })}</tbody></table></div>
    </section>
    <section className="report-section" aria-labelledby="correlations-title"><h3 id="correlations-title">Связи признаков и активности</h3><p className="report-note">ρ от −1 до 1 показывает направление и силу монотонной связи. Значимость оценивается по q ≤ 0,05 с учётом множественных проверок. Связь не означает причинность.</p><CorrelationTable items={report.correlations} /></section>
    <section className="report-section" aria-labelledby="topics-title"><h3 id="topics-title">Тематические группы</h3>
      {report.clusters.status === 'available' ? <>
        <p className="report-note">Групп: {report.clusters.selectedK}. Силуэт: {number(report.clusters.silhouette)}. Термины описывают тексты; они не определяют личность пользователя.</p>
        <p className="notice">Силуэт, близкий к нулю, указывает на слабо отделённые группы. Это вычисленное разбиение текстов; устойчивость тем при изменении выборки и начального состояния здесь не подтверждена.</p>
        <ol className="topic-list">{report.clusters.items.map((item) => <li key={item.index}><div className="topic-heading"><h4>Группа {item.index + 1}</h4><span>{item.size} публ.</span></div><p>{item.terms.map((term) => term.length > 100 ? `${term.slice(0, 100)}…` : term).join(' · ') || 'Нет описательных терминов'}</p><small>Среднее «Нравится»: {number(item.averageLikes)}</small></li>)}</ol>
        {report.clusters.items.some((item) => item.terms.some((term) => term.length > 100)) && <p className="report-note">Длинные термины на экране сокращены. Полные значения доступны в JSON и CSV.</p>}
      </> : <p className="empty-inline">Тематические группы не определены. Для вычисления разбиения нужно не менее пяти пригодных текстов с различающимся содержанием; их количество само по себе не гарантирует устойчивости.</p>}
    </section>
    <section className="report-section method-section" aria-labelledby="method-title"><h3 id="method-title">Метод и ограничения</h3>
      <p>Наблюдение — отдельная публикация. Корреляция Спирмена рассчитана по полным парам наблюдений; пропуски исключаются отдельно для каждой пары. Поправка Бенджамини — Хохберга учитывает все пригодные проверки.</p>
      <p>Тексты преобразуются в TF-IDF; KMeans сравнивает разбиения по коэффициенту силуэта. Начальное состояние фиксировано (seed 42), верхний предел — {job.maxClusters} групп. Различия в возрасте публикаций и полноте получения данных ограничивают интерпретацию.</p>
      {report.warnings.length > 0 && <ul className="report-warnings">{report.warnings.map((warning, index) => <li key={index}>{warning}</li>)}</ul>}
      <p className="source-meta">Алгоритм {report.algorithmVersion} · схема {report.schemaVersion} · задание <span className="technical-id">{job.id}</span>. Отчёт использует неизменяемый снимок данных на момент запуска. Лимит: 1000 публикаций и 2 000 000 символов, без автоматического сокращения.</p>
    </section>
  </article>
}
