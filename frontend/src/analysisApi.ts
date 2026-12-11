export type Metric = 'likes' | 'replies' | 'reposts'
export type Feature = 'textLength' | 'hourUtc' | 'hashtagCount'
export type JobStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'
export interface ActivityDay { date: string; count: number; likes: string | null; replies: string | null; reposts: string | null }
export interface Correlation { feature: Feature; metric: Metric; n: number; rho: number; pValue: number; qValue: number; significant: boolean }
export interface AnalysisReport {
  schemaVersion: number
  algorithmVersion: string
  jobId: string
  sample: {
    count: number; textCount: number; metricsAvailable: Record<Metric, number>
    from: string; to: string; synthetic: boolean; partial: boolean
  }
  overview: {
    averageTextLength: number | null; medianTextLength: number | null; postsPerDay: number
    metrics: Record<Metric, { total: string; available: number; mean: number | null }>
  }
  activity: ActivityDay[]
  correlations: Correlation[]
  clusters: {
    status: 'available' | 'insufficient_data'
    silhouette: number | null; selectedK: number | null
    items: { index: number; size: number; terms: string[]; averageLikes: number | null }[]
  }
  warnings: string[]
}
export interface AnalysisJob {
  id: string; sourceId: string; sourceName: string
  platform: 'archive' | 'bluesky' | 'mastodon'; datasetKind: 'personal' | 'synthetic'; partial: boolean
  coverage?: 'PARTIAL' | 'UNKNOWN'
  status: JobStatus; createdAt: string; startedAt: string | null; finishedAt: string | null
  attempts: number; from: string | null; to: string | null; maxClusters: number
  error: string | null; result: AnalysisReport | null
}
export interface JobPage { items: AnalysisJob[]; page: number; size: number; total: number }
export const analysesPath = '/api/analyses'
export const statusLabels: Record<JobStatus, string> = {
  QUEUED: 'В очереди', RUNNING: 'Вычисляется', COMPLETED: 'Готов', FAILED: 'Ошибка', CANCELLED: 'Отменён',
}
export const metricLabels: Record<Metric, string> = { likes: 'Нравится', replies: 'Ответы', reposts: 'Репосты' }
export const featureLabels: Record<Feature, string> = { textLength: 'Длина текста', hourUtc: 'Час публикации (UTC)', hashtagCount: 'Число хештегов' }
export function isPending(job: AnalysisJob) { return job.status === 'QUEUED' || job.status === 'RUNNING' }
