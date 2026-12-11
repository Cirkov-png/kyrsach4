import { useEffect, useRef, useState, type FormEvent } from 'react'
import { errorMessage, type ProtectedRequest } from './api'
import {
  countFormat, metrics, sourceLabel, sourcesPath,
  type PostPage, type Sort, type Source, type SourcePost, type SourceSummary,
} from './sourceApi'

interface Filters {
  q: string
  from: string
  to: string
  sort: Sort
}

const initialFilters: Filters = { q: '', from: '', to: '', sort: 'newest' }
const dateFormat = new Intl.DateTimeFormat('ru', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC',
})

function utcDate(value: string) {
  const date = new Date(value)
  return Number.isFinite(date.valueOf()) ? dateFormat.format(date) : '—'
}

function nextDay(value: string) {
  const date = new Date(`${value}T00:00:00.000Z`)
  date.setUTCDate(date.getUTCDate() + 1)
  return date.toISOString()
}

export function SourcePosts({ source, authorized, onBack }: {
  source: Source
  authorized: ProtectedRequest
  onBack: () => void
}) {
  const [filters, setFilters] = useState(initialFilters)
  const [page, setPage] = useState(0)
  const [posts, setPosts] = useState<PostPage | null>(null)
  const [summary, setSummary] = useState<SourceSummary | null>(null)
  const [postError, setPostError] = useState('')
  const [summaryError, setSummaryError] = useState('')
  const [postsAttempt, setPostsAttempt] = useState(0)
  const [summaryAttempt, setSummaryAttempt] = useState(0)
  const heading = useRef<HTMLHeadingElement>(null)
  const sourcePath = `${sourcesPath}/${source.id}`
  const common = new URLSearchParams()
  if (filters.q) common.set('q', filters.q)
  if (filters.from) common.set('from', `${filters.from}T00:00:00.000Z`)
  if (filters.to) common.set('to', nextDay(filters.to))
  const summaryQuery = common.toString()
  common.set('sort', filters.sort)
  common.set('page', String(page))
  common.set('size', '20')
  const postsQuery = common.toString()

  useEffect(() => { heading.current?.focus() }, [])

  useEffect(() => {
    let active = true
    authorized<PostPage>(`${sourcePath}/posts?${postsQuery}`)
      .then((result) => { if (active) setPosts(result) })
      .catch((cause: unknown) => { if (active) setPostError(errorMessage(cause)) })
    return () => { active = false }
  }, [authorized, sourcePath, postsQuery, postsAttempt])

  useEffect(() => {
    let active = true
    authorized<SourceSummary>(`${sourcePath}/summary${summaryQuery ? `?${summaryQuery}` : ''}`)
      .then((result) => { if (active) setSummary(result) })
      .catch((cause: unknown) => { if (active) setSummaryError(errorMessage(cause)) })
    return () => { active = false }
  }, [authorized, sourcePath, summaryQuery, summaryAttempt])

  function applyFilters(next: Filters) {
    const filterChanged = next.q !== filters.q || next.from !== filters.from || next.to !== filters.to
    if (filterChanged) {
      setSummary(null)
      setSummaryError('')
    }
    if (filterChanged || next.sort !== filters.sort || page !== 0) {
      setPosts(null)
      setPostError('')
      setPage(0)
    }
    setFilters(next)
  }

  function changePage(next: number) {
    setPosts(null)
    setPostError('')
    setPage(next)
  }

  return (
    <div className="source-posts">
      <button type="button" className="button button-quiet source-back" onClick={onBack}>← К источникам</button>
      <div className="source-posts-heading">
        <p className="source-label">{sourceLabel(source)}</p>
        <h2 ref={heading} tabIndex={-1}>{source.displayName}</h2>
        <SourceBadges source={source} />
      </div>
      <PublicationFilters onApply={applyFilters} />
      {summaryError && <LoadError title="Сводка недоступна" error={summaryError} onRetry={() => {
        setSummaryError('')
        setSummaryAttempt((value) => value + 1)
      }} />}
      {summary && <SummaryPanel summary={summary} />}
      {!summary && !summaryError && <p className="source-loading" role="status">Загружаем сводку…</p>}
      <section className="source-inventory" aria-labelledby="publication-list">
        <h2 id="publication-list">Публикации</h2>
        {postError && <LoadError title="Публикации недоступны" error={postError} onRetry={() => {
          setPostError('')
          setPostsAttempt((value) => value + 1)
        }} />}
        {!posts && !postError && <p className="panel feedback-panel" role="status">Загружаем публикации…</p>}
        {posts?.items.length === 0 && <p className="panel feedback-panel" role="status">По этим фильтрам публикаций нет.</p>}
        {posts?.items.map((post) => <PostCard key={post.externalId} post={post} />)}
        {posts && posts.total > posts.size && <Pagination result={posts} onChange={changePage} />}
      </section>
    </div>
  )
}

function PublicationFilters({ onApply }: { onApply: (filters: Filters) => void }) {
  const [error, setError] = useState('')

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const q = String(fields.get('q') ?? '').trim()
    const from = String(fields.get('from') ?? '')
    const to = String(fields.get('to') ?? '')
    const sort = String(fields.get('sort')) as Sort
    if (from && to && from > to) {
      setError('Дата окончания не может быть раньше даты начала.')
      return
    }
    setError('')
    onApply({ q, from, to, sort })
  }

  return (
    <form className="panel publication-filters" aria-label="Фильтры публикаций" onSubmit={submit}
      onReset={() => {
        setError('')
        onApply(initialFilters)
      }}>
      <div className="field filter-query">
        <label htmlFor="post-search">Поиск по тексту</label>
        <input id="post-search" type="search" name="q" maxLength={200} placeholder="Слово или фраза" />
      </div>
      <div className="field">
        <label htmlFor="post-from">С даты</label>
        <input id="post-from" name="from" type="date" min="0001-01-01" max="9999-12-30" aria-describedby="filter-date-hint" />
      </div>
      <div className="field">
        <label htmlFor="post-to">По дату включительно</label>
        <input id="post-to" name="to" type="date" min="0001-01-01" max="9999-12-30" aria-describedby="filter-date-hint" />
      </div>
      <div className="field">
        <label htmlFor="post-sort">Сортировка</label>
        <select id="post-sort" name="sort">
          <option value="newest">Сначала новые</option>
          <option value="oldest">Сначала ранние</option>
          <option value="likes">По отметкам «Нравится»</option>
          <option value="replies">По ответам</option>
          <option value="reposts">По репостам</option>
        </select>
      </div>
      <div className="publication-filter-actions">
        <button type="submit" className="button button-primary">Применить</button>
        <button type="reset" className="button button-quiet">Сбросить</button>
        <p id="filter-date-hint" className="source-meta">Даты и время в UTC.</p>
      </div>
      {error && <p className="notice notice-error publication-filter-error" role="alert">{error}</p>}
    </form>
  )
}

function SummaryPanel({ summary }: { summary: SourceSummary }) {
  return (
    <section className="panel source-summary" aria-labelledby="source-summary-title">
      <h2 id="source-summary-title">Сводка по выборке</h2>
      {summary.firstPublishedAt && summary.lastPublishedAt && (
        <p className="source-meta">{utcDate(summary.firstPublishedAt)} – {utcDate(summary.lastPublishedAt)} UTC</p>
      )}
      <dl className="source-summary-grid">
        <div>
          <dt>Публикации</dt>
          <dd>{countFormat.format(summary.postCount)}
            <small>{countFormat.format(summary.textPostCount)} с текстом</small>
          </dd>
        </div>
        <div>
          <dt>Средняя длина текста</dt>
          <dd>{summary.averageTextLength === null ? '—' : countFormat.format(summary.averageTextLength)}
            <small>{summary.averageTextLength === null ? 'Нет текста для расчёта' : 'символов'}</small>
          </dd>
        </div>
        {metrics.map((metric) => {
          const value = summary[metric.code]
          return (
            <div key={metric.code}>
              <dt>{metric.label}</dt>
              <dd>{value.available && /^\d+$/.test(value.total) ? countFormat.format(BigInt(value.total)) : '—'}
                <small>Доступно для {countFormat.format(value.available)} из {countFormat.format(summary.postCount)}</small>
              </dd>
            </div>
          )
        })}
      </dl>
    </section>
  )
}

function PostCard({ post }: { post: SourcePost }) {
  return (
    <article className="panel publication-card">
      <div className="publication-meta">
        <time dateTime={post.publishedAt}>{utcDate(post.publishedAt)} UTC</time>
        {post.language && <span>Язык: {post.language}</span>}
      </div>
      {post.text ? <p className="publication-text">{post.text}</p> : <p className="source-meta">Публикация без текста.</p>}
      {post.hashtags && post.hashtags.length > 0 && (
        <p className="publication-tags">{post.hashtags.map((tag) => tag.startsWith('#') ? tag : `#${tag}`).join(' ')}</p>
      )}
      <dl className="publication-counts">
        {metrics.map((metric) => {
          const value = post.metrics[metric.code]
          return (
            <div key={metric.code}>
              <dt>{metric.label}</dt>
              <dd>{value === null ? 'Нет данных' : countFormat.format(value)}</dd>
            </div>
          )
        })}
      </dl>
      {post.metricsObservedAt && <p className="source-meta">Счётчики на {utcDate(post.metricsObservedAt)} UTC.</p>}
    </article>
  )
}

function Pagination({ result, onChange }: { result: PostPage; onChange: (page: number) => void }) {
  const pages = Math.ceil(result.total / result.size)
  return (
    <nav className="publication-pagination" aria-label="Страницы публикаций">
      <button type="button" className="button button-secondary" disabled={result.page === 0} onClick={() => onChange(result.page - 1)}>Назад</button>
      <span>Страница {result.page + 1} из {pages}</span>
      <button type="button" className="button button-secondary" disabled={result.page + 1 >= pages} onClick={() => onChange(result.page + 1)}>Дальше</button>
    </nav>
  )
}

function LoadError({ title, error, onRetry }: { title: string; error: string; onRetry: () => void }) {
  return (
    <div className="notice notice-error sources-load-error" role="alert">
      <p><strong>{title}.</strong> {error}</p>
      <button type="button" className="button button-secondary" onClick={onRetry}>Загрузить снова</button>
    </div>
  )
}

export function SourceBadges({ source }: { source: Source }) {
  return (
    <div className="source-badges">
      {source.datasetKind === 'synthetic' && <span className="status-pill">Учебные данные</span>}
      <span className="status-pill source-partial">{source.partial ? 'Загружена часть публикаций' : 'Полнота источника неизвестна'}</span>
    </div>
  )
}
