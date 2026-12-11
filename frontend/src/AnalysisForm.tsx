import { useState, type FormEvent } from 'react'
import { errorMessage, type ProtectedRequest } from './api'
import { analysesPath, type AnalysisJob } from './analysisApi'
import { datePeriod } from './analysisUtils'
import { sourceLabel, type Source } from './sourceApi'

export function AnalysisForm({ authorized, sources, allowed, onCreated }: {
  authorized: ProtectedRequest; sources: Source[]; allowed: boolean; onCreated: (job: AnalysisJob) => void
}) {
  const [selected, setSelected] = useState('')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [maxClusters, setMaxClusters] = useState(5)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const sourceId = sources.some((source) => source.id === selected) ? selected : sources[0]?.id ?? ''
  const source = sources.find((item) => item.id === sourceId)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    if (!sourceId || !allowed || busy) return
    let period: { from: string | null; to: string | null }
    try { period = datePeriod(from, to) }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Проверьте даты.'); return }
    setBusy(true)
    try {
      const job = await authorized<AnalysisJob>(analysesPath, {
        method: 'POST', body: { sourceId, ...period, maxClusters },
      })
      onCreated(job)
    } catch (cause) { setError(errorMessage(cause)) }
    finally { setBusy(false) }
  }

  return <section className="analysis-create" aria-labelledby="create-analysis-title">
    <h2 id="create-analysis-title">Новый анализ</h2>
    <p className="report-note">Выберите источник и период. Расчёт сохранится в истории вместе со снимком данных.</p>
    {!allowed && <p className="notice">Для запуска дайте <a href="#consents">согласие на анализ данных</a>. Сохранённые отчёты доступны в истории.</p>}
    {!sources.length ? <div className="empty-inline"><p>Сначала добавьте собственный архив или подключите профиль.</p><a className="button button-primary" href="#sources">Добавить источник</a></div> : <form onSubmit={submit} className="analysis-form">
      <fieldset disabled={busy || !allowed}>
        <div className="field"><label htmlFor="analysis-source">Источник</label><select id="analysis-source" value={sourceId} onChange={(event) => setSelected(event.target.value)}>{sources.map((item) => <option key={item.id} value={item.id}>{item.displayName} · {sourceLabel(item)} · {item.postCount} публ.</option>)}</select></div>
        {source && <p className="source-meta">{source.datasetKind === 'synthetic' ? 'Искусственные данные: только техническая проверка.' : 'Личные данные.'} {source.partial ? 'Источник содержит неполную выборку.' : 'Полнота истории источника не установлена.'}</p>}
        <div className="date-fields">
          <div className="field"><label htmlFor="analysis-from">С даты (UTC)</label><input id="analysis-from" type="date" value={from} max={to || '9999-12-30'} onChange={(event) => setFrom(event.target.value)} /></div>
          <div className="field"><label htmlFor="analysis-to">По дату включительно (UTC)</label><input id="analysis-to" type="date" value={to} min={from || undefined} max="9999-12-30" onChange={(event) => setTo(event.target.value)} /></div>
        </div>
        <p className="source-meta">Пустые даты выбирают все доступные публикации. Используется UTC, последняя дата включается целиком.</p>
        <div className="field"><label htmlFor="analysis-clusters">Максимум тематических групп</label><select id="analysis-clusters" value={maxClusters} onChange={(event) => setMaxClusters(Number(event.target.value))}>{[2, 3, 4, 5, 6, 7, 8].map((value) => <option key={value} value={value}>{value}</option>)}</select><small>Алгоритм выберет пригодное число групп в пределах лимита.</small></div>
        <button className="button button-primary" type="submit" disabled={!sourceId || source?.postCount === 0}>{busy ? 'Создаём задание…' : 'Запустить анализ'}</button>
        {source?.postCount === 0 && <p className="source-meta">В выбранном источнике нет публикаций.</p>}
      </fieldset>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
    </form>}
  </section>
}
