import { useEffect, useRef, useState, type FormEvent } from 'react'
import { errorMessage, type ProtectedRequest } from './api'

export function DeleteAccount({ authorized, onDeleted }: { authorized: ProtectedRequest; onDeleted: () => void }) {
  const [expanded, setExpanded] = useState(false)
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const input = useRef<HTMLInputElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  useEffect(() => { if (expanded) input.current?.focus() }, [expanded])
  function close() { setExpanded(false); setPassword(''); setError(''); trigger.current?.focus() }
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!password || busy) return
    setBusy(true); setError('')
    try { await authorized<void>('/api/me', { method: 'DELETE', body: { password } }); onDeleted() }
    catch (cause) { setError(errorMessage(cause)) }
    finally { setBusy(false) }
  }
  return <section className="account-deletion" aria-labelledby="delete-account-title">
    <h2 id="delete-account-title">Удаление аккаунта</h2><p>Аккаунт, источники, публикации и результаты анализа будут удалены. Активные задания прекратятся. Отменить удаление нельзя.</p>
    <button ref={trigger} className="button button-danger" aria-expanded={expanded} aria-controls={expanded ? 'delete-account-confirmation' : undefined} disabled={busy} onClick={() => expanded ? close() : setExpanded(true)}>Удалить аккаунт</button>
    {expanded && <form id="delete-account-confirmation" className="delete-account-form" onSubmit={submit}>
      <p>Подтвердите удаление паролем от аккаунта.</p><div className="field"><label htmlFor="delete-account-password">Текущий пароль для удаления</label><input ref={input} id="delete-account-password" type="password" autoComplete="current-password" value={password} required disabled={busy} onChange={(event) => setPassword(event.target.value)} /></div>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
      <div className="form-actions"><button className="button button-secondary" type="button" disabled={busy} onClick={close}>Сохранить аккаунт</button><button className="button button-danger-solid" disabled={busy || !password} type="submit">{busy ? 'Удаляем аккаунт…' : 'Удалить аккаунт и данные'}</button></div>
    </form>}
  </section>
}
