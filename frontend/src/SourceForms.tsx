import { useState, type FormEvent } from 'react'
import { errorMessage, type ProtectedRequest } from './api'
import { sourcesPath, sourceTimeout, type Platform, type SourceUpdate } from './sourceApi'

interface SourceFormProps {
  allowed: boolean
  busy: boolean
  authorized: ProtectedRequest
  onComplete: (update: SourceUpdate) => void
  onPending: (busy: boolean) => void
}

const archiveLimit = 5 * 1024 * 1024

export function ArchiveForm({ allowed, busy, authorized, onComplete, onPending }: SourceFormProps) {
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const fields = new FormData(form)
    const file = fields.get('archive')
    if (!(file instanceof File) || !file.size) {
      setError('Выберите непустой JSON-файл.')
      return
    }
    if (file.size > archiveLimit) {
      setError('Размер файла превышает 5 МиБ.')
      return
    }

    setError('')
    onPending(true)
    try {
      let document: unknown
      try {
        const utf8 = new TextDecoder('utf-8', { fatal: true })
        document = JSON.parse(utf8.decode(await file.arrayBuffer()))
      } catch {
        setError('Проверьте, что файл содержит корректный JSON в кодировке UTF-8.')
        return
      }

      const personal = typeof document === 'object' && document !== null
        && 'datasetKind' in document && document.datasetKind === 'personal'
      const confirmed = fields.get('ownership') === 'on'
      if (personal && !confirmed) {
        setError('Подтвердите право на загрузку личного архива.')
        return
      }

      const result = await authorized<SourceUpdate>(`${sourcesPath}/import`, {
        method: 'POST',
        body: file,
        dataAuthorized: personal && confirmed,
        timeout: sourceTimeout,
      })
      form.reset()
      onComplete(result)
    } catch (cause) {
      setError(errorMessage(cause))
    } finally {
      onPending(false)
    }
  }

  return (
    <details className="panel source-action">
      <summary>Загрузить JSON-архив</summary>
      <div className="source-action-body">
        <p>Загрузите собственные публикации в формате JSON. <a href="/examples/archive.analysis.synthetic.json" download>Скачать учебный набор для анализа</a> — 24 искусственные публикации для проверки отчётов. Это техническая демонстрация, а не данные исследования. Доступен и <a href="/examples/archive.synthetic.json" download>минимальный пример формата</a> с двумя записями.</p>
        {!allowed && <ConsentRequired title="Анализ данных" />}
        <form onSubmit={submit}>
          <fieldset className="source-form" disabled={!allowed || busy}>
            <div className="field">
              <label htmlFor="source-archive">Файл архива</label>
              <input id="source-archive" name="archive" type="file" accept=".json,application/json" required aria-describedby="archive-help" onChange={() => setError('')} />
              <small id="archive-help">JSON в UTF-8, до 5 МиБ.</small>
            </div>
            <label className="check-field">
              <input type="checkbox" name="ownership" />
              <span>У меня есть право загружать данные из личного архива. Для учебного архива отметка не требуется.</span>
            </label>
            <button type="submit" className="button button-primary">Импортировать архив</button>
          </fieldset>
          {error && <p className="notice notice-error source-form-feedback" role="alert">{error}</p>}
        </form>
      </div>
    </details>
  )
}

export function ConnectForm({ allowed, busy, authorized, onComplete, onPending }: SourceFormProps) {
  const [platform, setPlatform] = useState<Platform>('bluesky')
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const fields = new FormData(form)
    const handle = String(fields.get('handle') ?? '').trim()
    if (!handle) {
      setError('Введите имя аккаунта.')
      return
    }

    setError('')
    onPending(true)
    try {
      const result = await authorized<SourceUpdate>(`${sourcesPath}/connect`, {
        method: 'POST',
        body: { platform, handle, confirmOwnership: fields.get('ownership') === 'on' },
        timeout: sourceTimeout,
      })
      form.reset()
      setPlatform('bluesky')
      onComplete(result)
    } catch (cause) {
      setError(errorMessage(cause))
    } finally {
      onPending(false)
    }
  }

  return (
    <details className="panel source-action">
      <summary>Подключить профиль</summary>
      <div className="source-action-body">
        {!allowed && <ConsentRequired title="Получение данных из внешнего источника" />}
        <form onSubmit={submit}>
          <fieldset className="source-form" disabled={!allowed || busy}>
            <div className="field">
              <label htmlFor="source-platform">Платформа</label>
              <select id="source-platform" value={platform} onChange={(event) => {
                setPlatform(event.target.value as Platform)
                setError('')
              }}>
                <option value="bluesky">Bluesky</option>
                <option value="mastodon">Mastodon</option>
              </select>
            </div>
            <div className="field">
              <label htmlFor="source-handle">Имя аккаунта</label>
              <input
                id="source-handle"
                name="handle"
                type="text"
                placeholder={platform === 'bluesky' ? 'имя.bsky.social' : '@имя@mastodon.social'}
                autoComplete="off"
                spellCheck={false}
                maxLength={254}
                required
                aria-describedby="handle-help"
              />
              <small id="handle-help">
                {platform === 'bluesky'
                  ? 'Введите имя аккаунта Bluesky, например name.bsky.social.'
                  : 'Поддерживаются аккаунты mastodon.social. Введите @имя@mastodon.social.'}
              </small>
            </div>
            <label className="check-field">
              <input type="checkbox" name="ownership" required />
              <span>Это мой профиль. Я разрешаю получить его публичные публикации.</span>
            </label>
            <button type="submit" className="button button-primary">Подключить</button>
          </fieldset>
          {error && <p className="notice notice-error source-form-feedback" role="alert">{error}</p>}
        </form>
      </div>
    </details>
  )
}

function ConsentRequired({ title }: { title: string }) {
  return <p className="notice">Для этой операции нужно согласие «{title}». <a href="#consents">Перейти к согласиям</a>.</p>
}
