// Shared app data (status, voices, projects) with explicit refresh after changes.
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api, type ProjectCard, type Settings, type Status, type Voice } from './api'
import { useJobs } from './jobs'

type Ctx = {
  status: Status | null; voices: Voice[]; projects: ProjectCard[]; settings: Settings | null; offline: boolean
  refresh: () => Promise<void>
}
const DataContext = createContext<Ctx | null>(null)

export function DataProvider({ children }: { children: ReactNode }) {
  const [status, setStatus] = useState<Status | null>(null)
  const [voices, setVoices] = useState<Voice[]>([])
  const [projects, setProjects] = useState<ProjectCard[]>([])
  const [settings, setSettings] = useState<Settings | null>(null)
  const [offline, setOffline] = useState(false)
  const { jobs } = useJobs()

  const refresh = useCallback(async () => {
    try {
      const [s, v, p, st] = await Promise.all([api.status(), api.voices(), api.projects(), api.settings()])
      setStatus(s); setVoices(v); setProjects(p); setSettings(st); setOffline(false)
    } catch { setOffline(true) }
  }, [])

  useEffect(() => { refresh() }, [refresh])
  // refresh when a job that changes shared data finishes
  const finished = jobs.filter((j) => j.state === 'done' && ['download', 'voice', 'preview', 'topic', 'narrate'].includes(j.kind)).map((j) => j.id).join()
  useEffect(() => { if (finished) refresh() }, [finished, refresh])

  const value = useMemo(() => ({ status, voices, projects, settings, offline, refresh }), [status, voices, projects, settings, offline, refresh])
  return <DataContext.Provider value={value}>{children}</DataContext.Provider>
}

export function useData() {
  const c = useContext(DataContext)
  if (!c) throw new Error('useData outside DataProvider')
  return c
}
