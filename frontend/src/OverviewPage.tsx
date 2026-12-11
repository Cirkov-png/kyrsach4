import { useEffect, useState } from 'react'
import { errorMessage, type Consent, type ProtectedRequest, type User } from './api'
import { analysesPath, isPending, type JobPage } from './analysisApi'
import { utcDate } from './analysisUtils'
import { JobStatus } from './AnalysesPage'
import { countFormat, sourceLabel, sourcesPath, type Source } from './sourceApi'
import { overviewStep, coverageLabel, requestedPeriod } from './researchState'
import './research.css'

export function OverviewPage({ authorized, user }: { authorized: ProtectedRequest; user: User }) {
  const [sources, setSources] = useState<Source[] | null>(null)
  const [history, setHistory] = useState<JobPage | null>(null)
  const [consents, setConsents] = useState<Consent[] | null>(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    let active = true
    let timer: number | undefined
    setError('')
    async function load() {
      try {
        const [items, jobs, permissions] = await Promise.all([authorized<Source[]>(sourcesPath), authorized<JobPage>(`${analysesPath}?page=0&size=5`), authorized<Consent[]>('/api/consents')])
        if (!active) return
        setSources(items); setHistory(jobs); setConsents(permissions)
        if (jobs.items.some(isPending)) timer = window.setTimeout(load, 4000)
      } catch (cause) { if (active) setError(errorMessage(cause)) }
    }
    void load()
    return () => { active = false; window.clearTimeout(timer) }
  }, [authorized, attempt])
  if (error) return <div className="feedback-panel"><p className="notice notice-error" role="alert">{error}</p><button className="button button-secondary" onClick={() => setAttempt((value) => value + 1)}>Загрузить обзор снова</button></div>
  if (!sources || !history || !consents) return <div className="overview-skeleton" aria-busy="true"><p role="status">Собираем обзор исследования…</p><div /><div /></div>
  const allowed = consents.some((item) => item.purpose === 'DATA_ANALYSIS' && item.granted)
  const hasData = sources.some((source) => source.postCount > 0)
  const next = overviewStep(allowed, sources.length, hasData)
  return <div className="research-page overview-page">
    <div className="overview-introduction"><p>{user.displayName}, здесь собраны ваши источники и результаты исследования.</p><a className="button button-primary" href={next.href}>{next.label}<svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6" /></svg></a></div>
    <dl className="overview-ledger"><div><dt>Источники</dt><dd>{countFormat.format(sources.length)}</dd></div><div><dt>Сохранённые публикации</dt><dd>{countFormat.format(sources.reduce((sum, item) => sum + item.postCount, 0))}</dd></div><div><dt>Задания анализа</dt><dd>{countFormat.format(history.total)}</dd></div></dl>
    <div className="overview-layout">
      <section className="overview-primary" aria-labelledby="overview-sources-title"><div className="section-heading"><h2 id="overview-sources-title">Рабочие данные</h2><a href="#sources">Управление источниками</a></div>
        {!hasData ? <div className="empty-research"><h3>{next.title}</h3><p>{next.description}</p></div> : <ul className="overview-source-list">{sources.map((source) => <li key={source.id}><div><h3>{source.displayName}</h3><p>{sourceLabel(source)} · {source.datasetKind === 'synthetic' ? 'Искусственные данные' : 'Личные данные'}{' · ' + coverageLabel(source.partial)}</p></div><span>{countFormat.format(source.postCount)} публ.</span></li>)}</ul>}
      </section>
      <aside className="research-guide" aria-labelledby="guide-title"><h2 id="guide-title">От данных к выводам</h2><ol><li><strong>Разрешения</strong><p>{allowed ? 'Согласие на анализ действует.' : 'Предоставьте согласие перед запуском анализа.'} Управлять целями обработки можно в любой момент.</p></li><li><strong>Наблюдения</strong><p>Выберите один источник и период UTC. Каждый расчёт использует свой неизменяемый снимок публикаций.</p></li><li><strong>Интерпретация</strong><p>Проверьте размер выборки, пропуски и ограничения. Статистическая связь не означает причинность.</p></li></ol></aside>
    </div>
    <section className="overview-recent" aria-labelledby="recent-title"><div className="section-heading"><h2 id="recent-title">Последние задания</h2><a href="#analyses">Вся история</a></div>
      {!history.items.length ? <p className="empty-inline">Расчётов пока нет. После запуска здесь появятся состояние задания и сохранённый отчёт.</p> : <ul className="recent-job-list">{history.items.map((job) => <li key={job.id}><a href={`#analyses?job=${encodeURIComponent(job.id)}`}><span className="job-name">{job.sourceName}</span><span className="job-meta">{utcDate(job.createdAt)} UTC · {requestedPeriod(job.from, job.to)}</span><JobStatus job={job} /><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" width="18" height="18" aria-hidden="true"><path d="m9 6 6 6-6 6" /></svg></a></li>)}</ul>}
    </section>
    <p className="overview-footnote">Только ваши разрешённые данные. Искусственные наборы отмечаются отдельно и используются для технической проверки.</p>
  </div>
}
