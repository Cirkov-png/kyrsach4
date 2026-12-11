import { useEffect, useState } from 'react'
import { errorMessage, type ProtectedRequest } from './api'
import { analysesPath, isPending, type AnalysisJob, type JobPage } from './analysisApi'

export function useAnalysisJobs(authorized: ProtectedRequest) {
  const [page, setPage] = useState(0)
  const [jobs, setJobs] = useState<JobPage | null>(null)
  const [selectedId, setSelectedId] = useState<string | null>(() => new URLSearchParams(location.hash.split('?')[1] ?? '').get('job'))
  const [selected, setSelected] = useState<AnalysisJob | null>(null)
  const [listError, setListError] = useState('')
  const [detailError, setDetailError] = useState('')
  const [revision, setRevision] = useState(0)
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState('')

  useEffect(() => {
    function syncSelection() {
      setSelectedId(new URLSearchParams(location.hash.split('?')[1] ?? '').get('job'))
      setActionError('')
    }
    window.addEventListener('hashchange', syncSelection)
    return () => window.removeEventListener('hashchange', syncSelection)
  }, [])

  useEffect(() => {
    let active = true
    let timer: number | undefined
    setJobs(null); setListError('')
    async function load() {
      try {
        const result = await authorized<JobPage>(`${analysesPath}?page=${page}&size=10`)
        if (!active) return
        setJobs(result); setListError('')
        if (result.items.some(isPending)) timer = window.setTimeout(load, 3000)
      } catch (cause) {
        if (active) setListError(errorMessage(cause))
      }
    }
    void load()
    return () => { active = false; window.clearTimeout(timer) }
  }, [authorized, page, revision])

  useEffect(() => {
    let active = true
    let timer: number | undefined
    setSelected(null); setDetailError('')
    if (!selectedId) return
    async function load() {
      try {
        const result = await authorized<AnalysisJob>(`${analysesPath}/${encodeURIComponent(selectedId!)}`)
        if (!active) return
        setSelected(result); setDetailError('')
        if (isPending(result)) timer = window.setTimeout(load, 2500)
      } catch (cause) {
        if (active) setDetailError(errorMessage(cause))
      }
    }
    void load()
    return () => { active = false; window.clearTimeout(timer) }
  }, [authorized, selectedId, revision])

  async function cancel() {
    if (!selected || !isPending(selected) || busy) return
    setBusy(true); setActionError('')
    try {
      await authorized<AnalysisJob>(`${analysesPath}/${selected.id}/cancel`, { method: 'POST' })
      setRevision((value) => value + 1)
    } catch (cause) { setActionError(errorMessage(cause)) }
    finally { setBusy(false) }
  }
  function select(id: string) {
    setSelectedId(id); setActionError('')
    history.replaceState(null, '', `${location.pathname}${location.search}#analyses?job=${encodeURIComponent(id)}`)
  }
  function created(job: AnalysisJob) { setPage(0); select(job.id); setRevision((value) => value + 1) }
  function refresh() { setRevision((value) => value + 1) }
  return { page, setPage, jobs, selectedId, selected, listError, detailError, busy, actionError, select, created, cancel, refresh }
}
