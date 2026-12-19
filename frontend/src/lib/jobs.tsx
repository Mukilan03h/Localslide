// Live job feed from the server (Server-Sent Events), plus helpers to wait for one job.
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api, type Job } from './api'

type Ctx = {
  jobs: Job[]
  connected: boolean
  wait: (job: Job) => Promise<Job>
  track: (job: Job) => void
}
const JobsContext = createContext<Ctx | null>(null)

export function JobsProvider({ children }: { children: ReactNode }) {
  const [jobs, setJobs] = useState<Job[]>([])
  const [connected, setConnected] = useState(false)
  const waiters = useRef(new Map<string, ((j: Job) => void)[]>())

  const settle = useCallback((list: Job[]) => {
    for (const j of list) {
      if (['done', 'failed', 'cancelled'].includes(j.state) && waiters.current.has(j.id)) {
        waiters.current.get(j.id)!.forEach((fn) => fn(j)); waiters.current.delete(j.id)
      }
    }
  }, [])

  useEffect(() => {
    let es: EventSource | null = null
    let retry: ReturnType<typeof setTimeout>
    const open = () => {
      es = new EventSource('/api/events')
      es.onopen = () => setConnected(true)
      es.onmessage = (e) => { const list = JSON.parse(e.data) as Job[]; setJobs(list); settle(list) }
      es.onerror = () => { setConnected(false); es?.close(); retry = setTimeout(open, 1500) }
    }
    open()
    return () => { es?.close(); clearTimeout(retry) }
  }, [settle])

  const wait = useCallback((job: Job) => new Promise<Job>((resolve) => {
    if (['done', 'failed', 'cancelled'].includes(job.state)) return resolve(job)
    const list = waiters.current.get(job.id) ?? []
    list.push(resolve); waiters.current.set(job.id, list)
    // in case the job finished before we started listening
    api.jobs().then(settle).catch(() => {})
  }), [settle])

  const track = useCallback((job: Job) => setJobs((cur) => (cur.some((j) => j.id === job.id) ? cur : [job, ...cur])), [])

  const value = useMemo(() => ({ jobs, connected, wait, track }), [jobs, connected, wait, track])
  return <JobsContext.Provider value={value}>{children}</JobsContext.Provider>
}

export function useJobs() {
  const c = useContext(JobsContext)
  if (!c) throw new Error('useJobs outside JobsProvider')
  return c
}

/** The live version of one job, by id. */
export function useJob(id: string | null | undefined) {
  const { jobs } = useJobs()
  return id ? jobs.find((j) => j.id === id) ?? null : null
}

/** Start a job, follow it, and resolve with its result (throws with the job's error message). */
export function useRunner() {
  const { wait, track } = useJobs()
  return useCallback(async <T = any,>(start: Promise<Job>, onStart?: (j: Job) => void): Promise<T> => {
    const j = await start
    track(j); onStart?.(j)
    const done = await wait(j)
    if (done.state === 'failed') throw new Error(done.error || 'The task failed.')
    if (done.state === 'cancelled') throw new Error('Cancelled. Finished work is kept.')
    return done.result as T
  }, [wait, track])
}
