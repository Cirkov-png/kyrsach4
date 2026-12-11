import { useEffect, useRef, useState } from 'react'
import { errorMessage, type ProtectedRequest, type User } from './api'
import { ProfilePage } from './ProfilePage'
import { ConsentPage } from './ConsentPage'
import { AuditPage } from './AuditPage'
import { SourcesPage } from './SourcesPage'
import { OverviewPage } from './OverviewPage'
import { AnalysesPage } from './AnalysesPage'

type View = 'overview' | 'profile' | 'consents' | 'sources' | 'analyses' | 'audit'

interface WorkspaceProps {
  user: User
  authorized: ProtectedRequest
  onProfileSaved: (updated: User) => void
  onLogout: () => Promise<void>
  onDeleted: () => void
}

const links = [
  { view: 'overview', title: 'Обзор' },
  { view: 'sources', title: 'Источники' },
  { view: 'analyses', title: 'Анализы' },
  { view: 'consents', title: 'Согласия' },
  { view: 'profile', title: 'Профиль' },
  { view: 'audit', title: 'Журнал операций' },
] as const

function currentView(): View {
  const hash = location.hash.slice(1).split('?')[0]
  if (hash === 'consents' || hash === 'sources' || hash === 'audit' || hash === 'profile' || hash === 'analyses') return hash
  return 'overview'
}

export function Workspace({ user, authorized, onProfileSaved, onLogout, onDeleted }: WorkspaceProps) {
  const [selected, setSelected] = useState(currentView)
  const [logoutBusy, setLogoutBusy] = useState(false)
  const [logoutError, setLogoutError] = useState('')
  const heading = useRef<HTMLHeadingElement>(null)
  const admin = user.roles.includes('ADMIN')
  const view = selected === 'audit' && !admin ? 'profile' : selected
  const title = links.find((link) => link.view === view)?.title

  useEffect(() => {
    function update() { setSelected(currentView()) }
    window.addEventListener('hashchange', update)
    return () => window.removeEventListener('hashchange', update)
  }, [])

  useEffect(() => {
    heading.current?.focus()
  }, [view])

  async function logout() {
    setLogoutError('')
    setLogoutBusy(true)
    try {
      await onLogout()
      if (location.hash) history.replaceState(null, '', location.pathname + location.search)
    } catch (error) {
      setLogoutError(errorMessage(error))
    } finally {
      setLogoutBusy(false)
    }
  }

  return (
    <div className={`workspace view-${view}`}>
      <a className="skip-link" href="#workspace-content" onClick={(event) => {
        event.preventDefault()
        document.getElementById('workspace-content')?.focus()
      }}>К содержимому</a>
      <header className="topbar">
        <div className="topbar-content">
          <a className="wordmark" href="#overview">
            <span className="brand-mark" aria-hidden="true" />
            Цифровой портрет
          </a>
          <div className="account-menu">
            <span className="account-avatar" aria-hidden="true">{Array.from(user.displayName.trim())[0]?.toLocaleUpperCase('ru') || 'П'}</span>
            <span className="account-name">{user.displayName}</span>
            <button type="button" className="button button-quiet" onClick={logout} disabled={logoutBusy}>
              {logoutBusy ? 'Выходим…' : 'Выйти'}
            </button>
          </div>
        </div>
      </header>
      <div className="workspace-layout">
        <nav className="section-nav" aria-label="Личный кабинет">
          {links.filter((link) => link.view !== 'audit' || admin).map((link) => (
            <a
              key={link.view}
              href={`#${link.view}`}
              aria-current={view === link.view ? 'page' : undefined}
            >
              <NavIcon view={link.view} />{link.title}
            </a>
          ))}
          <p className="nav-footnote">Исследуйте наблюдаемые связи.<br />Проверяйте ограничения.</p>
        </nav>
        <main id="workspace-content" className="workspace-main" tabIndex={-1}>
          <h1 ref={heading} tabIndex={-1}>{title}</h1>
          {logoutError && <p className="notice notice-error" role="alert">{logoutError}</p>}
          {view === 'profile' && (
            <ProfilePage user={user} authorized={authorized} onProfileSaved={onProfileSaved} onDeleted={() => {
              history.replaceState(null, '', location.pathname + location.search)
              onDeleted()
            }} />
          )}
          {view === 'overview' && <OverviewPage user={user} authorized={authorized} />}
          {view === 'analyses' && <AnalysesPage authorized={authorized} />}
          {view === 'consents' && <ConsentPage authorized={authorized} />}
          {view === 'sources' && <SourcesPage authorized={authorized} />}
          {view === 'audit' && <AuditPage authorized={authorized} />}
        </main>
      </div>
    </div>
  )
}

function NavIcon({ view }: { view: View }) {
  const paths: Record<View, string> = {
    overview: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
    sources: 'M4 5c0-2 16-2 16 0s-16 2-16 0Zm0 0v7c0 3 16 3 16 0V5M4 12v7c0 3 16 3 16 0v-7',
    analyses: 'M4 3v17h17M8 16v-5M13 16V6M18 16v-8',
    consents: 'm12 3 8 3v6c0 5-8 9-8 9s-8-4-8-9V6l8-3Zm-4 9 3 3 5-6',
    profile: 'M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a8 6 0 0 1 16 0v2',
    audit: 'M6 3h12v18H6zM9 8h6M9 12h6M9 16h4',
  }
  return <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinejoin="round" strokeLinecap="round" aria-hidden="true"><path d={paths[view]} /></svg>
}
