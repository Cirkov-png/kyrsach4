import { useState, type FormEvent } from 'react'
import { ApiError, errorMessage, request, type Session } from './api'

interface AuthPageProps {
  onAuthenticated: (session: Session) => void
  restoreError: string
}

export function AuthPage({ onAuthenticated, restoreError }: AuthPageProps) {
  const [mode, setMode] = useState<'login' | 'register'>('login')
  const [busy, setBusy] = useState(false)
  const [showPassword, setShowPassword] = useState(false)
  const [error, setError] = useState('')
  const register = mode === 'register'

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const email = String(fields.get('email') ?? '').trim()
    const password = String(fields.get('password') ?? '')
    const displayName = String(fields.get('displayName') ?? '').trim()
    const passwordSize = new TextEncoder().encode(password).length

    if (register && (!displayName || passwordSize < 10 || passwordSize > 72)) {
      setError(!displayName
        ? 'Введите имя профиля.'
        : 'Пароль должен занимать от 10 до 72 байт. Сократите длинный пароль или добавьте символы.')
      return
    }

    setError('')
    setBusy(true)
    try {
      const session = await request<Session>(`/api/auth/${mode}`, {
        method: 'POST',
        body: register ? { email, password, displayName } : { email, password },
        sessionRequest: true,
      })
      onAuthenticated(session)
    } catch (cause) {
      setError(!register && cause instanceof ApiError && cause.status === 401
        ? 'Проверьте электронную почту и пароль.'
        : errorMessage(cause))
    } finally {
      setBusy(false)
    }
  }

  function switchMode() {
    setMode(register ? 'login' : 'register')
    setShowPassword(false)
    setError('')
  }

  return (
    <main className="auth-layout">
      <section className="auth-intro" aria-label="О приложении">
        <div className="auth-brand"><span className="brand-mark" aria-hidden="true" /><span>Цифровой портрет</span></div>
        <div className="intro-content">
          <h2 className="intro-title">Ваши публикации.<br />Новый взгляд.</h2>
          <p className="intro-text">
            Исследуйте связи между публикациями и откликом на них. От исходных записей до сохранённого отчёта.
          </p>
          <div className="auth-capabilities" aria-label="Возможности исследования">
            <div><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><path d="M4 20V4m0 16h17M8 16v-5m5 5V6m5 10v-8" /></svg><span><strong>Активность в деталях</strong><small>Публикации и доступные реакции по дням</small></span></div>
            <div><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><circle cx="6" cy="7" r="3" /><circle cx="18" cy="17" r="3" /><path d="m8 9 8 6M16 5h4m-2-2v4M3 19h5" /></svg><span><strong>Наблюдаемые связи</strong><small>Признаки публикаций и отклик аудитории</small></span></div>
            <div><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><path d="M4 5h16v14H4zM8 9h8M8 13h5" /></svg><span><strong>Темы и результаты</strong><small>Тематические группы и выгрузка отчёта</small></span></div>
          </div>
        </div>
        <p className="auth-footnote">Вы управляете источниками и согласиями на обработку.</p>
      </section>
      <section className="auth-main" aria-labelledby="auth-title">
        <div className="auth-panel">
          <h1 id="auth-title">{register ? 'Создать аккаунт' : 'Войти в кабинет'}</h1>
          <div className="switch-mode">
            <span>{register ? 'Уже есть аккаунт?' : 'Первый раз здесь?'}</span>
            <button type="button" className="text-button" onClick={switchMode} disabled={busy}>
              {register ? 'Войти' : 'Создать аккаунт'}
            </button>
          </div>
          {restoreError && <p className="notice" role="status">{restoreError}</p>}
          {error && <p className="notice notice-error" role="alert">{error}</p>}
          <form key={mode} className="auth-form" onSubmit={submit}>
            {register && (
              <div className="field">
                <label htmlFor="register-name">Имя профиля</label>
                <input id="register-name" name="displayName" autoComplete="name" required maxLength={120} />
              </div>
            )}
            <div className="field">
              <label htmlFor="auth-email">Электронная почта</label>
              <input id="auth-email" name="email" type="email" autoComplete="email" required maxLength={254} />
            </div>
            <div className="field">
              <label htmlFor="auth-password">Пароль</label>
              <div className="password-control">
                <input
                  id="auth-password"
                  name="password"
                  type={showPassword ? 'text' : 'password'}
                  autoComplete={register ? 'new-password' : 'current-password'}
                  aria-describedby={register ? 'password-help' : undefined}
                  required
                />
                <button
                  className="text-button"
                  type="button"
                  aria-controls="auth-password"
                  onClick={() => setShowPassword(!showPassword)}
                >
                  {showPassword ? 'Скрыть' : 'Показать'}
                </button>
              </div>
              {register && <small id="password-help">От 10 до 72 байт. Кириллица занимает больше одного байта.</small>}
            </div>
            <button className="button button-primary" type="submit" disabled={busy}>
              {busy ? 'Подождите…' : register ? 'Зарегистрироваться' : 'Войти'}
            </button>
          </form>
        </div>
      </section>
    </main>
  )
}
