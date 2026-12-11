import { useEffect, useRef, useState } from 'react'
import { errorMessage, type Consent, type ProtectedRequest } from './api'
import { ArchiveForm, ConnectForm } from './SourceForms'
import { SourceBadges, SourcePosts } from './SourcePosts'
import { countFormat, sourceLabel, sourceTimestamp, sourcesPath, sourceTimeout, updateMessage, type Source, type SourceUpdate } from './sourceApi'
import './sources.css'

export function SourcesPage({ authorized }: { authorized: ProtectedRequest }) {
  const [sources, setSources] = useState<Source[] | null>(null)
  const [consents, setConsents] = useState<Consent[] | null>(null)
  const [selected, setSelected] = useState<Source | null>(null)
  const [deleting, setDeleting] = useState<Source | null>(null)
  const [loadError, setLoadError] = useState('')
  const [consentError, setConsentError] = useState('')
  const [mutationError, setMutationError] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const canImport = consents?.some((consent) => consent.purpose === 'DATA_ANALYSIS' && consent.granted) ?? false
  const canConnect = consents?.some((consent) => consent.purpose === 'EXTERNAL_DATA_IMPORT' && consent.granted) ?? false

  useEffect(() => {
    let active = true
    authorized<Source[]>(sourcesPath)
      .then((items) => { if (active) setSources(items) })
      .catch((error: unknown) => { if (active) setLoadError(errorMessage(error)) })
    authorized<Consent[]>('/api/consents')
      .then((items) => { if (active) setConsents(items) })
      .catch((error: unknown) => { if (active) setConsentError(errorMessage(error)) })
    return () => { active = false }
  }, [authorized, attempt])

  function retry() {
    setLoadError('')
    setConsentError('')
    setAttempt((value) => value + 1)
  }

  function showUpdate(update: SourceUpdate) {
    setSources((items) => {
      if (items?.some((source) => source.id === update.source.id)) {
        return items.map((source) => source.id === update.source.id ? update.source : source)
      }
      return [update.source, ...(items ?? [])]
    })
    setMessage(updateMessage(update))
  }

  function pending(value: boolean) {
    setBusy(value)
    if (value) {
      setMessage('')
      setMutationError('')
    }
  }

  async function synchronize(source: Source) {
    pending(true)
    try {
      const update = await authorized<SourceUpdate>(`${sourcesPath}/${source.id}/sync`, {
        method: 'POST',
        timeout: sourceTimeout,
      })
      showUpdate(update)
    } catch (error) {
      setMutationError(errorMessage(error))
    } finally {
      pending(false)
    }
  }

  async function remove() {
    if (!deleting) return
    const source = deleting
    pending(true)
    try {
      await authorized<void>(`${sourcesPath}/${source.id}`, { method: 'DELETE' })
      setSources((items) => items?.filter((item) => item.id !== source.id) ?? [])
      setDeleting(null)
      setMessage('Источник, публикации, связанные задания и отчёты удалены.')
    } catch (error) {
      setMutationError(errorMessage(error))
    } finally {
      pending(false)
    }
  }

  if (selected) {
    return <SourcePosts source={selected} authorized={authorized} onBack={() => setSelected(null)} />
  }

  const formProps = { authorized, onComplete: showUpdate, onPending: pending, busy: busy || !sources }

  return (
    <div className="sources-content">
      <p className="section-description">Добавьте собственный архив или подключите профиль для просмотра публикаций и показателей активности.</p>
      {(loadError || consentError) && (
        <div className="notice notice-error sources-load-error" role="alert">
          <p>{loadError || 'Не удалось загрузить согласия.'}</p>
          <button type="button" className="button button-secondary" onClick={retry}>Загрузить снова</button>
        </div>
      )}
      {!consents && !consentError && <p className="source-loading" role="status">Проверяем разрешения…</p>}
      {consents && (
        <div className="source-actions">
          <ArchiveForm {...formProps} allowed={canImport} />
          <ConnectForm {...formProps} allowed={canConnect} />
        </div>
      )}
      {busy && <p className="source-loading" role="status">Выполняем операцию…</p>}
      {message && <p className="notice notice-success" role="status">{message}</p>}
      {mutationError && !deleting && <p className="notice notice-error" role="alert">{mutationError}</p>}
      <section className="source-inventory" aria-labelledby="sources-heading">
        <h2 id="sources-heading">Добавленные источники</h2>
        {sources === null && !loadError && <p className="panel feedback-panel" role="status">Загружаем источники…</p>}
        {sources?.length === 0 && <p className="panel feedback-panel" role="status">У вас пока нет источников.</p>}
        {sources?.map((source) => (
          <article className="panel source-card" key={source.id}>
            <header>
              <p className="source-label">{sourceLabel(source)}</p>
              <h3>{source.displayName}</h3>
              <p className="source-meta">{countFormat.format(source.postCount)} публ. {sourceTimestamp(source) && `· ${sourceTimestamp(source)}`}</p>
              <SourceBadges source={source} />
            </header>
            <div className="source-card-actions">
              <button type="button" className="button button-primary" disabled={busy} onClick={() => setSelected(source)}>Публикации</button>
              {source.kind === 'EXTERNAL' && (
                <button
                  type="button"
                  className="button button-secondary"
                  disabled={busy || !canConnect}
                  aria-describedby={!canConnect ? 'sync-consent-help' : undefined}
                  onClick={() => synchronize(source)}
                >Синхронизировать</button>
              )}
              <button type="button" className="button button-danger" disabled={busy} onClick={() => {
                setMutationError('')
                setDeleting(source)
              }}>Удалить источник</button>
            </div>
          </article>
        ))}
        {!canConnect && sources?.some((source) => source.kind === 'EXTERNAL') && (
          <p id="sync-consent-help" className="source-meta">Для синхронизации дайте <a href="#consents">согласие на получение данных из внешнего источника</a>.</p>
        )}
      </section>
      {deleting && (
        <DeleteSourceDialog
          source={deleting}
          busy={busy}
          error={mutationError}
          onClose={() => {
            setDeleting(null)
            setMutationError('')
          }}
          onConfirm={remove}
        />
      )}
    </div>
  )
}

function DeleteSourceDialog({ source, busy, error, onClose, onConfirm }: {
  source: Source
  busy: boolean
  error: string
  onClose: () => void
  onConfirm: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const cancel = useRef<HTMLButtonElement>(null)
  useEffect(() => {
    const modal = dialog.current
    modal?.showModal()
    cancel.current?.focus()
    return () => { if (modal?.open) modal.close() }
  }, [])

  return (
    <dialog
      ref={dialog}
      className="source-dialog"
      aria-labelledby="delete-source-title"
      aria-describedby="delete-source-description"
      onCancel={(event) => {
        event.preventDefault()
        if (!busy) onClose()
      }}
    >
      <h2 id="delete-source-title">Удалить источник?</h2>
      <p id="delete-source-description">Источник «{source.displayName}», его публикации, связанные задания и отчёты будут удалены без возможности восстановления. Если нужны результаты, сначала сохраните экспорт JSON или CSV в истории анализов.</p>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
      <div className="source-dialog-actions">
        <button ref={cancel} type="button" className="button button-secondary" disabled={busy} onClick={onClose}>Отмена</button>
        <button type="button" className="button button-danger-solid" disabled={busy} onClick={onConfirm}>
          {busy ? 'Удаляем…' : 'Удалить'}
        </button>
      </div>
    </dialog>
  )
}
