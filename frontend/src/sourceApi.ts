import { formatDate } from './api'

export type Platform = 'bluesky' | 'mastodon'
export type Sort = 'newest' | 'oldest' | 'likes' | 'replies' | 'reposts'

export interface Source {
  id: string
  kind: 'ARCHIVE' | 'EXTERNAL'
  platform: Platform | 'archive'
  authority: string
  profileExternalId: string
  displayName: string
  datasetKind: 'personal' | 'synthetic'
  lastSyncedAt: string | null
  partial: boolean
  postCount: number
  handle: string | null
}

export interface SourceUpdate {
  source: Source
  inserted: number
  updated: number
  unchanged: number
}

export const metrics = [
  { code: 'likes', label: 'Отметки «Нравится»' },
  { code: 'replies', label: 'Ответы' },
  { code: 'reposts', label: 'Репосты' },
] as const

type MetricCode = typeof metrics[number]['code']

export interface SourcePost {
  externalId: string
  publishedAt: string
  text: string
  language: string | null
  hashtags: string[] | null
  metricsObservedAt: string | null
  metrics: Record<MetricCode, number | null>
}

export interface PostPage {
  items: SourcePost[]
  page: number
  size: number
  total: number
}

type MetricSummary = { total: string; available: number }

export type SourceSummary = Record<MetricCode, MetricSummary> & {
  postCount: number
  textPostCount: number
  firstPublishedAt: string | null
  lastPublishedAt: string | null
  averageTextLength: number | null
}

export const sourcesPath = '/api/sources'
export const sourceTimeout = 55_000
export const platformNames = { bluesky: 'Bluesky', mastodon: 'Mastodon', archive: 'Архив' }
export const countFormat = new Intl.NumberFormat('ru')

export function updateMessage(update: SourceUpdate): string {
  return `Добавлено: ${update.inserted}, обновлено: ${update.updated}, без изменений: ${update.unchanged}.`
}

export function sourceLabel(source: Source): string {
  const platform = platformNames[source.platform]
  if (source.handle) return `${platform} · ${source.handle}`
  return source.kind === 'ARCHIVE' && source.platform !== 'archive' ? `Архив · ${platform}` : platform
}

export function sourceTimestamp(source: Source): string {
  const label = source.kind === 'ARCHIVE' ? 'Загрузка' : 'Синхронизация'
  return source.lastSyncedAt ? `${label}: ${formatDate(source.lastSyncedAt)}` : ''
}
