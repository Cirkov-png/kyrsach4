import { useEffect, useState } from 'react'
import { errorMessage, formatDate, type AuditEvent, type ProtectedRequest } from './api'

const actionNames: Record<string, string> = {
  ACCOUNT_REGISTERED: 'Создан аккаунт',
  LOGIN: 'Выполнен вход',
  LOGOUT: 'Завершена сессия',
  SESSION_REFRESHED: 'Обновлена сессия',
  PROFILE_UPDATED: 'Изменён профиль',
  CONSENT_GRANTED: 'Предоставлено согласие',
  CONSENT_REVOKED: 'Отозвано согласие',
  ARCHIVE_IMPORTED: 'Импортирован архив',
  SOURCE_CONNECTED: 'Подключён профиль',
  SOURCE_SYNCED: 'Синхронизирован источник',
  SOURCE_DELETED: 'Удалён источник',
  ANALYSIS_CREATED: 'Создано задание анализа',
  ANALYSIS_COMPLETED: 'Сохранён отчёт анализа',
  ANALYSIS_CANCELLED: 'Отменён анализ',
  ACCOUNT_DELETED: 'Удалён аккаунт',
}

const purposeNames: Record<string, string> = {
  EXTERNAL_DATA_IMPORT: 'Получение внешних данных',
  DATA_ANALYSIS: 'Анализ данных',
}

export function AuditPage({ authorized }: { authorized: ProtectedRequest }) {
  const [events, setEvents] = useState<AuditEvent[] | null>(null)
  const [error, setError] = useState('')
  const [retryCount, setRetryCount] = useState(0)

  useEffect(() => {
    let active = true
    authorized<AuditEvent[]>('/api/admin/audit')
      .then((items) => { if (active) setEvents(items) })
      .catch((cause: unknown) => { if (active) setError(errorMessage(cause)) })
    return () => { active = false }
  }, [authorized, retryCount])

  if (error) {
    return (
      <div className="panel feedback-panel">
        <p className="notice notice-error" role="alert">{error}</p>
        <button className="button button-secondary" type="button" onClick={() => {
          setError('')
          setRetryCount((count) => count + 1)
        }}>Загрузить снова</button>
      </div>
    )
  }
  if (!events) return <p className="panel feedback-panel" role="status">Загружаем журнал…</p>
  if (!events.length) return <p className="panel feedback-panel" role="status">В журнале пока нет записей.</p>

  return (
    <section className="panel audit-panel" aria-label="Записи журнала">
      <ul className="audit-list">
        {events.map((entry) => (
          <li key={entry.id} className="audit-entry">
            <div>
              <strong>{actionNames[entry.action] ?? entry.action}</strong>
              {entry.purpose && <p>{purposeNames[entry.purpose] ?? entry.purpose}</p>}
            </div>
            {entry.actorId && <code title="Идентификатор пользователя">{entry.actorId}</code>}
            <time dateTime={entry.createdAt}>{formatDate(entry.createdAt)}</time>
          </li>
        ))}
      </ul>
    </section>
  )
}
