import { useEffect, useRef, useState } from 'react'
import { errorMessage, type Consent, type ProtectedRequest } from './api'
import { isPending, statusLabels, type AnalysisJob } from './analysisApi'
import { utcDate } from './analysisUtils'
import { AnalysisForm } from './AnalysisForm'
import { AnalysisReportView } from './AnalysisReport'
import { sourcesPath, type Source } from './sourceApi'
import { useAnalysisJobs } from './useAnalysisJobs'
import { requestedPeriod, coverageLabel } from './researchState'
import './research.css'

export function JobStatus({ job }: { job: AnalysisJob }) {
  return <span className={`status-pill job-status-${job.status.toLowerCase()}`}>{statusLabels[job.status]}</span>
}

export function AnalysesPage({ authorized }: { authorized: ProtectedRequest }) {
  const state = useAnalysisJobs(authorized)
  const [sources, setSources] = useState<Source[] | null>(null)
  const [consents, setConsents] = useState<Consent[] | null>(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  const detailHeading = useRef<HTMLHeadingElement>(null)
  const { selected } = state
  useEffect(() => {
    let active = true
    setError('')
    Promise.all([authorized<Source[]>(sourcesPath), authorized<Consent[]>('/api/consents')])
      .then(([items, permissions]) => { if (active) { setSources(items); setConsents(permissions) } })
      .catch((cause) => { if (active) setError(errorMessage(cause)) })
    return () => { active = false }
  }, [authorized, attempt])
  useEffect(() => { if (selected) detailHeading.current?.focus() }, [selected?.id])

  return <div className="research-page">
    <p className="section-description">От источника к проверяемому результату: статистика публикаций, связи с активностью и тематические группы.</p>
    <div className="analysis-workbench">
      {error ? <div className="feedback-panel"><p className="notice notice-error" role="alert">{error}</p><button className="button button-secondary" onClick={() => setAttempt((value) => value + 1)}>Повторить загрузку</button></div>
        : !sources || !consents ? <p className="feedback-panel" role="status">Загружаем источники и разрешения…</p>
          : <AnalysisForm authorized={authorized} sources={sources} allowed={consents.some((item) => item.purpose === 'DATA_ANALYSIS' && item.granted)} onCreated={state.created} />}
      <section className="analysis-history" aria-labelledby="history-title">
        <div className="section-heading"><h2 id="history-title">История заданий</h2><button className="text-button" onClick={state.refresh}>Обновить</button></div>
        <p className="report-note">Активные задания обновляются автоматически.</p>
        {state.listError && <p className="notice notice-error" role="alert">{state.listError} Нажмите «Обновить», чтобы повторить.</p>}
        {!state.jobs && !state.listError && <p className="empty-inline" role="status">Загружаем историю…</p>}
        {state.jobs?.total === 0 && <div className="empty-inline"><h3>Здесь появится первый расчёт</h3><p>После первого расчёта результат сохранится здесь, в том числе после выхода из кабинета.</p></div>}
        <ol className="job-list">{state.jobs?.items.map((job) => <li key={job.id}>
          <button className="job-select" aria-current={state.selectedId === job.id ? 'true' : undefined} onClick={() => state.select(job.id)}>
            <span className="job-name">{job.sourceName}</span><JobStatus job={job} />
            <span className="job-meta">{utcDate(job.createdAt)} UTC · {job.datasetKind === 'synthetic' ? 'Искусственные' : 'Личные данные'}{' · ' + coverageLabel(job.partial)}</span>
            <span className="job-meta">Период: {requestedPeriod(job.from, job.to)}</span>
          </button>
        </li>)}</ol>
        {state.jobs && state.jobs.total > 10 && <nav className="publication-pagination" aria-label="Страницы истории">
          <button className="button button-secondary" disabled={state.page === 0} onClick={() => state.setPage((value) => value - 1)}>Назад</button>
          <span>Страница {state.page + 1} из {Math.ceil(state.jobs.total / 10)}</span>
          <button className="button button-secondary" disabled={(state.page + 1) * 10 >= state.jobs.total} onClick={() => state.setPage((value) => value + 1)}>Далее</button>
        </nav>}
      </section>
    </div>
    {state.selectedId && !selected && !state.detailError && <p role="status" className="feedback-panel">Открываем задание…</p>}
    {state.detailError && <div className="notice notice-error" role="alert"><p>{state.detailError}</p><button className="button button-secondary" onClick={state.refresh}>Повторить загрузку задания</button></div>}
    {selected && selected.status !== 'COMPLETED' && <section className="job-detail" aria-labelledby="job-detail-title">
      <div className="section-heading"><h2 id="job-detail-title" ref={detailHeading} tabIndex={-1}>{selected.sourceName}</h2><JobStatus job={selected} /></div>
      <p className="report-note" role="status">{selected.status === 'QUEUED' ? 'Задание ожидает обработки. Можно закрыть страницу — расчёт продолжится на сервере.' : selected.status === 'RUNNING' ? 'Выполняется расчёт по сохранённому снимку. Результат появится здесь автоматически.' : selected.status === 'CANCELLED' ? 'Расчёт отменён. Чтобы повторить, создайте новый анализ.' : 'Вычисление завершилось ошибкой. Проверьте источник и разрешения, затем запустите новый анализ.'}</p>
      <dl className="report-facts"><div><dt>Создано</dt><dd>{utcDate(selected.createdAt)} UTC</dd></div><div><dt>Попыток вычисления</dt><dd>{selected.attempts} из 3</dd></div><div><dt>Период [с; до), UTC</dt><dd>{utcDate(selected.from)} — {utcDate(selected.to)}</dd></div></dl>
      {selected.error && <p className="notice notice-error">{selected.error}</p>}
      {state.actionError && <p className="notice notice-error" role="alert">{state.actionError}</p>}
      {isPending(selected) && <button className="button button-secondary" disabled={state.busy} onClick={state.cancel}>{state.busy ? 'Отменяем…' : 'Отменить задание'}</button>}
    </section>}
    {selected?.status === 'COMPLETED' && selected.result && <AnalysisReportView job={selected} authorized={authorized} />}
    {selected?.status === 'COMPLETED' && !selected.result && <p className="notice notice-error" role="alert">Отчёт не получен. Нажмите «Обновить», чтобы повторить загрузку.</p>}
  </div>
}
