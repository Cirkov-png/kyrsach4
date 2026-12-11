import { useEffect, useState } from 'react'
import { errorMessage, formatDate, type Consent, type ProtectedRequest, type Purpose } from './api'

const purposes = [
  {
    code: 'EXTERNAL_DATA_IMPORT',
    title: 'Получение данных из внешнего источника',
    description: 'Разрешает приложению получать публикации и показатели активности из подключённого вами профиля.',
  },
  {
    code: 'DATA_ANALYSIS',
    title: 'Анализ данных',
    description: 'Разрешает рассчитывать признаки цифрового портрета и искать связи с активностью по предоставленным данным.',
  },
] as const

export function ConsentPage({ authorized }: { authorized: ProtectedRequest }) {
  const [consents, setConsents] = useState<Consent[] | null>(null)
  const [loadError, setLoadError] = useState('')
  const [updateError, setUpdateError] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState<Purpose | null>(null)
  const [retryCount, setRetryCount] = useState(0)

  useEffect(() => {
    let active = true
    authorized<Consent[]>('/api/consents')
      .then((items) => { if (active) setConsents(items) })
      .catch((error: unknown) => { if (active) setLoadError(errorMessage(error)) })
    return () => { active = false }
  }, [authorized, retryCount])

  async function change(purpose: Purpose, granted: boolean) {
    setUpdateError('')
    setMessage('')
    setBusy(purpose)
    try {
      const saved = await authorized<Consent>(`/api/consents/${purpose}`, {
        method: 'PUT',
        body: { granted },
      })
      setConsents((items) => items && [...items.filter((item) => item.purpose !== purpose), saved])
      setMessage(granted ? 'Согласие предоставлено.' : 'Согласие отозвано.')
    } catch (error) {
      setUpdateError(errorMessage(error))
    } finally {
      setBusy(null)
    }
  }

  if (loadError) {
    return (
      <div className="panel feedback-panel">
        <p className="notice notice-error" role="alert">{loadError}</p>
        <button type="button" className="button button-secondary" onClick={() => {
          setLoadError('')
          setRetryCount((count) => count + 1)
        }}>Загрузить снова</button>
      </div>
    )
  }
  if (!consents) return <p className="panel feedback-panel" role="status">Загружаем согласия…</p>

  return (
    <>
      <p className="section-description">
        Управляйте разрешениями отдельно для каждой цели обработки. Согласие можно отозвать в любой момент.
      </p>
      {updateError && <p className="notice notice-error" role="alert">{updateError}</p>}
      {message && <p className="notice notice-success" role="status">{message}</p>}
      <div className="consent-list">
        {purposes.map(({ code, title, description }) => {
          const consent = consents.find((item) => item.purpose === code)
          const granted = consent?.granted ?? false
          return (
            <section className="panel consent-panel" key={code} aria-labelledby={`title-${code}`}>
              <div className="consent-info">
                <h2 id={`title-${code}`}>{title}</h2>
                <p>{description}</p>
                <div className="consent-meta">
                  <span className={`status-pill ${granted ? 'status-active' : ''}`}>
                    {granted ? 'Действует' : consent?.updatedAt ? 'Отозвано' : 'Не предоставлено'}
                  </span>
                  {consent?.updatedAt && <span>{formatDate(consent.updatedAt)}</span>}
                  {consent?.policyVersion && <span>Версия {consent.policyVersion}</span>}
                </div>
              </div>
              <button
                type="button"
                className={`button ${granted ? 'button-secondary' : 'button-primary'}`}
                disabled={busy !== null}
                onClick={() => change(code, !granted)}
              >
                {busy === code ? 'Сохраняем…' : granted ? 'Отозвать согласие' : 'Дать согласие'}
              </button>
            </section>
          )
        })}
      </div>
    </>
  )
}
