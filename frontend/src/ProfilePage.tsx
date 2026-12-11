import { useState, type FormEvent } from 'react'
import { errorMessage, type ProtectedRequest, type User } from './api'
import { DeleteAccount } from './DeleteAccount'

interface ProfilePageProps {
  user: User
  authorized: ProtectedRequest
  onProfileSaved: (updated: User) => void
  onDeleted: () => void
}

export function ProfilePage({ user, authorized, onProfileSaved, onDeleted }: ProfilePageProps) {
  const [editingName, setEditingName] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const role = user.roles.includes('ADMIN') ? 'Администратор' : 'Пользователь'
  const name = editingName ?? user.displayName

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setMessage('')
    if (!name.trim()) {
      setError('Введите имя профиля.')
      return
    }

    setBusy(true)
    try {
      const updated = await authorized<User>('/api/me', {
        method: 'PATCH',
        body: { displayName: name.trim() },
      })
      onProfileSaved(updated)
      setEditingName(null)
      setMessage('Изменения сохранены.')
    } catch (cause) {
      setError(errorMessage(cause))
    } finally {
      setBusy(false)
    }
  }

  return (
    <><section className="panel profile-panel" aria-labelledby="profile-settings">
      <h2 id="profile-settings">Настройки аккаунта</h2>
      <form onSubmit={submit} className="profile-form">
        <div className="field">
          <label htmlFor="profile-name">Имя профиля</label>
          <input
            id="profile-name"
            value={name}
            autoComplete="name"
            maxLength={120}
            required
            disabled={busy}
            onChange={(event) => {
              setEditingName(event.target.value)
              setMessage('')
            }}
          />
        </div>
        <dl className="profile-details">
          <div><dt>Электронная почта</dt><dd>{user.email}</dd></div>
          <div><dt>Роль</dt><dd>{role}</dd></div>
        </dl>
        <div className="form-actions">
          <button className="button button-primary" type="submit" disabled={busy || name.trim() === user.displayName}>
            {busy ? 'Сохраняем…' : 'Сохранить'}
          </button>
          {message && <p className="success-text" role="status">{message}</p>}
        </div>
        {error && <p className="notice notice-error" role="alert">{error}</p>}
      </form>
    </section><DeleteAccount authorized={authorized} onDeleted={onDeleted} /></>
  )
}
