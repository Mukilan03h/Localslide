// Typed client for the LocalSlide HTTP API.

export type Model = { key: string; label: string; kind: 'voice' | 'writer' | 'required'; licence: string; installed: boolean }
export type Writer = { provider: 'local' | 'nim' | 'openai'; label: string; sends_data: boolean; host: string | null }
export type Status = {
  version: string; home: string; cpu: number; ram_gb: number | null; os: string; slides_renderer: string | null
  writer: Writer; models: Model[]; voices: number; projects: number
}

export type JobStep = { label: string; state: 'running' | 'done' | 'failed' | 'cancelled'; started: number; ended: number | null }
export type Job = {
  id: string; kind: string; title: string; project: string | null
  state: 'queued' | 'running' | 'done' | 'failed' | 'cancelled'
  progress: number; message: string; steps: JobStep[]; result: any; error: string | null
  created: number; started: number | null; finished: number | null; position?: number | null
}

export type CleanReport = {
  level: string; method: string; seconds_in: number; seconds_out: number; snr_before: number; snr_after: number; clipped: number; note?: string
}
export type Draft = { id: string; report: CleanReport; problems: string[]; warnings: string[] }
export type Preview = { n: number; text: string; seconds: number; match: number; word_errors: number; ok: boolean; engine: string }
export type Voice = {
  name: string; seconds: number; cleaned: boolean; cleaning?: CleanReport; has_original: boolean
  consent: { sentence: string; heard: string; match: number; at: string }; previews: Preview[]
}

export type SlideStatus = 'none' | 'ready' | 'outdated' | 'silent' | 'hidden'
export type Slide = {
  n: number; uid: string; title: string; text: string; notes: string; hidden: boolean; warn: string[]
  script: string; flag: string; status: SlideStatus; review: string[]
  clip: { seconds: number; match: number; word_errors: number; ok: boolean } | null; audio_version: string | null
}
export type Output = { pptx: string; mp4: string | null; ok: boolean; problems: string[]; note: string; seconds: number; silent: number[]; made: number; took: number; slides: number }
export type Project = {
  id: string; name: string; source: 'file' | 'topic'; slides: Slide[]; created: number; updated: number
  outline?: { title: string; slides: { uid: string; title: string; bullets: string[]; code?: string }[] }
  topic?: string; audience?: string; output?: Output; has_output: boolean
}
export type ProjectCard = { id: string; name: string; source: string; slides: number; updated: number; narrated: number }

export type Settings = {
  writer: {
    provider: 'local' | 'nim' | 'openai'; local_model: string; temperature: number
    nim: { base_url: string; api_key: string; model: string; key_from_env?: boolean }
    openai: { base_url: string; api_key: string; model: string; key_from_env?: boolean }
  }
  voice: { engine: string; clean_level: string; takes: number; pause: number; tail: number }
  deck: { label: boolean; video: boolean; silent_seconds: number }
}

export class ApiError extends Error {}

async function call<T>(method: string, url: string, body?: unknown): Promise<T> {
  const init: RequestInit = { method }
  if (body instanceof FormData) init.body = body
  else if (body !== undefined) {
    init.body = JSON.stringify(body)
    init.headers = { 'Content-Type': 'application/json' }
  }
  let r: Response
  try {
    r = await fetch(url, init)
  } catch {
    throw new ApiError('LocalSlide is not running. Start it again with the start script.')
  }
  const text = await r.text()
  let data: any = null
  try { data = text ? JSON.parse(text) : null } catch { data = text }
  if (!r.ok) {
    const d = data?.detail
    throw new ApiError(typeof d === 'string' ? d : Array.isArray(d) ? d.map((x: any) => x.msg).join('; ') : `Request failed (${r.status})`)
  }
  return data as T
}

const enc = encodeURIComponent
export const api = {
  status: () => call<Status>('GET', '/api/status'),
  models: () => call<Model[]>('GET', '/api/models'),
  downloadModel: (k: string) => call<Job>('POST', `/api/models/${k}/download`),
  removeModel: (k: string) => call<Model[]>('DELETE', `/api/models/${k}`),

  settings: () => call<Settings>('GET', '/api/settings'),
  saveSettings: (s: Partial<Settings> | any) => call<{ settings: Settings; writer: Writer }>('PUT', '/api/settings', s),
  providerModels: (b: { provider: string; base_url: string; api_key: string }) => call<{ models: string[] }>('POST', '/api/providers/models', b),
  providerTest: (b: { provider: string; base_url: string; api_key: string; model: string }) =>
    call<{ ok: boolean; reply: string; seconds: number }>('POST', '/api/providers/test', b),

  jobs: () => call<Job[]>('GET', '/api/jobs'),
  cancel: (id: string) => call<Job>('POST', `/api/jobs/${id}/cancel`),

  transcribe: (blob: Blob, name = 'topic.webm') => {
    const f = new FormData(); f.append('file', blob, name)
    return call<{ text: string }>('POST', '/api/transcribe', f)
  },

  voices: () => call<Voice[]>('GET', '/api/voices'),
  consentLine: () => call<{ line: string }>('GET', '/api/consent-line'),
  draft: (blob: Blob, name: string, level: string) => {
    const f = new FormData(); f.append('file', blob, name); f.append('level', level)
    return call<Draft>('POST', '/api/voices/drafts', f)
  },
  reclean: (id: string, level: string) => call<Draft>('POST', `/api/voices/drafts/${id}/clean`, { level }),
  createVoice: (p: { name: string; draft_id: string; use: string; line: string; adult: boolean; consent: Blob; consentName: string }) => {
    const f = new FormData()
    f.append('name', p.name); f.append('draft_id', p.draft_id); f.append('use', p.use); f.append('line', p.line)
    f.append('adult', String(p.adult)); f.append('consent', p.consent, p.consentName)
    return call<{ voice: Voice; warnings: string[]; preview_job: Job | null }>('POST', '/api/voices', f)
  },
  deleteVoice: (n: string) => call<{ deleted: string; clips_removed: number }>('DELETE', `/api/voices/${enc(n)}`),
  previews: (n: string, lines?: string[]) => call<Job>('POST', `/api/voices/${enc(n)}/previews`, { lines }),
  compare: (voice: string, text: string, other?: File | null) => {
    const f = new FormData(); f.append('voice', voice); f.append('text', text)
    if (other) f.append('other', other)
    return call<Job>('POST', '/api/compare', f)
  },

  projects: () => call<ProjectCard[]>('GET', '/api/projects'),
  project: (id: string) => call<Project>('GET', `/api/projects/${enc(id)}`),
  upload: (file: File) => { const f = new FormData(); f.append('file', file); return call<Project>('POST', '/api/projects/upload', f) },
  fromTopic: (b: { topic: string; audience: string; count: number; notes: string }) => call<Job>('POST', '/api/projects/topic', b),
  deleteProject: (id: string) => call('DELETE', `/api/projects/${enc(id)}`),
  saveScripts: (id: string, scripts: Record<string, string>) => call<Project>('PATCH', `/api/projects/${enc(id)}/scripts`, { scripts }),
  saveOutline: (id: string, title: string, slides: any[]) => call<Project>('PUT', `/api/projects/${enc(id)}/outline`, { title, slides }),
  writeScripts: (id: string, b: { overwrite?: boolean; only?: string[]; run_code?: boolean }) => call<Job>('POST', `/api/projects/${enc(id)}/scripts`, b),
  narrate: (id: string, b: Record<string, unknown>) => call<Job>('POST', `/api/projects/${enc(id)}/narrate`, b),
  thumbs: (id: string) => call<Job>('POST', `/api/projects/${enc(id)}/thumbs`),

  url: {
    draft: (id: string, which: 'original' | 'cleaned') => `/api/voices/drafts/${id}/${which}.wav`,
    voice: (n: string, which: 'sample' | 'original') => `/api/voices/${enc(n)}/${which}.wav`,
    preview: (n: string, i: number, v?: string) => `/api/voices/${enc(n)}/previews/${i}.wav${v ? `?v=${v}` : ''}`,
    slideAudio: (id: string, uid: string, v?: string | null) => `/api/projects/${enc(id)}/audio/${uid}${v ? `?v=${v}` : ''}`,
    thumb: (id: string, n: number, v?: number) => `/api/projects/${enc(id)}/thumbs/${n}.png${v ? `?v=${v}` : ''}`,
    download: (id: string, kind: 'pptx' | 'mp4') => `/api/projects/${enc(id)}/download/${kind}`,
  },
}
