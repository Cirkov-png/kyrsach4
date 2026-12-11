export type Role = 'USER' | 'ADMIN'
export type Purpose = 'EXTERNAL_DATA_IMPORT' | 'DATA_ANALYSIS'

export interface User {
  id: string
  email: string
  displayName: string
  roles: Role[]
}

export interface Session {
  accessToken: string
  user: User
}

export interface Consent {
  purpose: Purpose
  granted: boolean
  policyVersion: string | null
  updatedAt: string | null
}

export interface AuditEvent {
  id: string
  actorId: string | null
  action: string
  purpose: Purpose | null
  createdAt: string
}

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message)
    this.name = 'ApiError'
  }
}

interface RequestOptions {
  method?: 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  body?: object
  dataAuthorized?: boolean
  timeout?: number
  accessToken?: string
  sessionRequest?: boolean
}

export type ProtectedRequest = <T>(
  path: string,
  options?: Pick<RequestOptions, 'method' | 'body' | 'dataAuthorized' | 'timeout'>,
) => Promise<T>

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const headers = new Headers({ Accept: 'application/json' })
  const { method, body, accessToken, sessionRequest, dataAuthorized, timeout = 15_000 } = options
  if (body) headers.set('Content-Type', 'application/json')
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`)
  if (sessionRequest) headers.set('X-Session-Request', '1')
  if (dataAuthorized) headers.set('X-Data-Authorized', '1')

  let response: Response
  try {
    response = await fetch(path, {
      method,
      headers,
      credentials: 'same-origin',
      cache: 'no-store',
      signal: AbortSignal.timeout(timeout),
      body: body instanceof File ? body : body && JSON.stringify(body),
    })
  } catch {
    throw new ApiError(0, 'Связь с сервером прервана. Повторите попытку.')
  }

  if (!response.ok) {
    const payload: unknown = await response.json().catch(() => null)
    const detail = payload && typeof payload === 'object' && 'detail' in payload
      ? payload.detail
      : null
    const message = response.status < 500 && typeof detail === 'string' && detail.trim()
      ? detail
      : 'Не удалось выполнить запрос. Повторите попытку.'
    throw new ApiError(response.status, message)
  }

  if (response.status === 204) return undefined as T

  try {
    return await response.json() as T
  } catch {
    throw new ApiError(response.status, 'Сервер вернул ответ в неожиданном формате.')
  }
}

export function errorMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : 'Произошла ошибка. Повторите попытку.'
}

const dateFormat = new Intl.DateTimeFormat('ru', {
  dateStyle: 'medium',
  timeStyle: 'short',
})

export function formatDate(date: string): string {
  const value = new Date(date)
  return Number.isFinite(value.valueOf()) ? dateFormat.format(value) : '—'
}
