import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { AuthPage } from './AuthPage'
import { Workspace } from './Workspace'
import { useSession } from './useSession'
import './styles.css'
import './interface.css'

function App() {
  const session = useSession()

  if (session.restoring) {
    return <main className="session-loader"><p role="status">Восстанавливаем сессию…</p></main>
  }
  if (!session.user) {
    return <AuthPage onAuthenticated={session.start} restoreError={session.restoreError} />
  }
  return (
    <Workspace
      user={session.user}
      authorized={session.authorized}
      onProfileSaved={session.setUser}
      onLogout={session.logout}
      onDeleted={session.clear}
    />
  )
}

const root = document.getElementById('root')
if (!root) throw new Error('Не найден контейнер приложения.')
createRoot(root).render(<StrictMode><App /></StrictMode>)
