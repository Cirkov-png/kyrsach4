import { useCallback, useEffect, useRef, useState } from 'react'
import { ApiError, request, type ProtectedRequest, type Session, type User } from './api'

const sessionRequest = { method: 'POST', sessionRequest: true } as const

export function useSession() {
  const accessToken = useRef<string | null>(null)
  const pendingRefresh = useRef<Promise<Session> | null>(null)
  const signingOut = useRef(false)
  const generation = useRef(0)
  const [user, setUser] = useState<User | null>(null)
  const [restoring, setRestoring] = useState(true)
  const [restoreError, setRestoreError] = useState('')

  const start = useCallback((session: Session) => {
    generation.current += 1
    accessToken.current = session.accessToken
    setRestoreError('')
    setUser(session.user)
  }, [])

  const clear = useCallback(() => {
    generation.current += 1
    accessToken.current = null
    setUser(null)
  }, [])

  const refresh = useCallback(() => {
    if (pendingRefresh.current) return pendingRefresh.current

    const startedIn = generation.current
    const operation = request<Session>('/api/auth/refresh', sessionRequest)
      .then((session) => {
        if (!signingOut.current && startedIn === generation.current) start(session)
        return session
      })
      .finally(() => {
        pendingRefresh.current = null
      })
    pendingRefresh.current = operation
    return operation
  }, [start])

  useEffect(() => {
    let active = true
    refresh()
      .catch((error: unknown) => {
        if (active && !(error instanceof ApiError && error.status === 401)) {
          setRestoreError('Не удалось восстановить сессию. Можно войти снова.')
        }
      })
      .finally(() => {
        if (active) setRestoring(false)
      })
    return () => { active = false }
  }, [refresh])

  const authorized: ProtectedRequest = useCallback(async <T,>(path: string, options = {}) => {
    const sent = accessToken.current
    if (!sent || signingOut.current) throw expiredSession()

    try {
      return await request<T>(path, { ...options, accessToken: sent })
    } catch (error) {
      if (!(error instanceof ApiError) || error.status !== 401) throw error
    }

    if (!accessToken.current || signingOut.current) throw expiredSession()
    if (sent === accessToken.current) {
      try {
        await refresh()
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) {
          clear()
          setRestoreError('Срок сессии истёк. Войдите снова.')
          throw expiredSession()
        }
        throw error
      }
    }

    if (!accessToken.current || signingOut.current) throw expiredSession()
    return request<T>(path, { ...options, accessToken: accessToken.current })
  }, [clear, refresh])

  async function logout() {
    signingOut.current = true
    try {
      await pendingRefresh.current?.catch(() => undefined)
      await request<void>('/api/auth/logout', sessionRequest)
      clear()
    } finally {
      signingOut.current = false
    }
  }

  return { user, start, setUser, restoring, restoreError, authorized, logout, clear }
}

function expiredSession() {
  return new ApiError(401, 'Срок сессии истёк. Войдите снова.')
}
