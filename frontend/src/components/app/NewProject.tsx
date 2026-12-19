import { ArrowRight, Mic } from 'lucide-react'
import { useRef, useState } from 'react'
import ClickSpark from '@/components/reactbits/ClickSpark'
import ElasticSlider from '@/components/reactbits/ElasticSlider'
import Folder from '@/components/reactbits/Folder'
import GlareHover from '@/components/reactbits/GlareHover'
import Magnet from '@/components/reactbits/Magnet'
import TextType from '@/components/reactbits/TextType'
import { api, type Job } from '@/lib/api'
import { useData } from '@/lib/data'
import { useJob, useRunner } from '@/lib/jobs'
import { navigate, Link } from '@/lib/router'
import { useToast } from '@/lib/toast'
import { cn } from '@/lib/utils'
import { JobRun } from './JobRun'
import { Spinner } from './Page'
import { Recorder, type Take } from './Recorder'

const IDEAS = [
  'How vaccines train the immune system',
  'Binary search, explained with a phone book',
  'Why the Roman Republic fell',
  'Photosynthesis for Year 8',
  'Our Q3 results for the board',
]

function Card({ children, className }: { children: React.ReactNode; className?: string }) {
  return (
    <GlareHover width="100%" height="100%" background="#fbf9f4" borderRadius="18px" borderColor="rgb(21 19 17 / 0.11)"
      glareColor="#ff4f1f" glareOpacity={0.08} glareAngle={-35} glareSize={260} transitionDuration={900}
      className={cn('h-full w-full !cursor-default !place-items-stretch', className)}>
      <div className="relative h-full w-full p-7">{children}</div>
    </GlareHover>
  )
}

export function TopicCard() {
  const [topic, setTopic] = useState('')
  const [focused, setFocused] = useState(false)
  const [audience, setAudience] = useState('First-year college students')
  const [count, setCount] = useState(6)
  const [notes, setNotes] = useState('')
  const [speak, setSpeak] = useState(false)
  const [hearing, setHearing] = useState(false)
  const [jobId, setJobId] = useState<string | null>(null)
  const job = useJob(jobId)
  const run = useRunner(); const notify = useToast(); const { status } = useData()
  const busy = !!job && (job.state === 'running' || job.state === 'queued')
  const writerReady = status ? (status.writer.provider !== 'local' || status.models.some((m) => m.kind === 'writer' && m.installed)) : true

  const onTake = async (t: Take | null) => {
    if (!t) return
    setHearing(true)
    try { const r = await api.transcribe(t.blob, t.name); setTopic(r.text); setSpeak(false); notify('Check the transcript', 'Fix any word that was heard wrongly, then create the slides.', 'info') }
    catch (e: any) { notify('Could not transcribe', e.message, 'error') }
    finally { setHearing(false) }
  }

  const create = async () => {
    try {
      const r = await run<{ id: string }>(api.fromTopic({ topic, audience, count, notes }), (j: Job) => setJobId(j.id))
      notify('Slides are ready', 'Read every script before narrating: the content is AI-written.', 'ok')
      navigate(`/studio/${encodeURIComponent(r.id)}`)
    } catch (e: any) { notify('Could not create the slides', e.message, 'error') }
  }

  const tooBroad = topic.trim().split(/\s+/).filter(Boolean).length === 1 && topic.trim().length > 0
  return (
    <Card>
      <div className="mb-6 flex items-baseline justify-between">
        <p className="tag"><span className="text-signal">A</span> — From a topic</p>
        <p className="font-mono text-[11px] text-mute">outline → scripts → voice</p>
      </div>
      <h3 className="headline mb-5 text-[30px] leading-[1.02]">Say what to teach.<br /><span className="text-mute">We draft the deck.</span></h3>

      <div className="relative">
        <textarea id="topic" aria-label="Topic" className="field min-h-[96px] resize-none pr-12 text-[16px]" maxLength={3000} value={topic}
          onFocus={() => setFocused(true)} onBlur={() => setFocused(false)} onChange={(e) => setTopic(e.target.value)} />
        {!topic && !focused && (
          <div className="pointer-events-none absolute top-[11px] left-[13px] text-[16px] text-mute">
            <TextType text={IDEAS} typingSpeed={38} deletingSpeed={18} pauseDuration={1900} cursorCharacter="▍" cursorColor="#ff4f1f" />
          </div>
        )}
        <button onClick={() => setSpeak((s) => !s)} className={cn('absolute top-2.5 right-2.5 grid size-8 place-items-center rounded-full transition', speak ? 'bg-signal text-white' : 'text-mute hover:bg-tape hover:text-ink')} aria-label="Speak the topic">
          <Mic className="size-4" />
        </button>
      </div>
      {tooBroad && <p className="mt-2 text-[12.5px] text-warn">A one-word topic is broad. Narrow it, e.g. “{topic.trim()} in everyday life”, or continue anyway.</p>}
      {speak && <div className="mt-3">{hearing ? <div className="flex items-center gap-2 text-[13px] text-ink-2"><Spinner /> Listening to your recording…</div> : <Recorder compact onTake={onTake} hint="Say the topic, audience and anything to include." />}</div>}

      <div className="mt-5 grid gap-5 sm:grid-cols-[1fr_200px]">
        <div><label className="label" htmlFor="aud">Audience</label><input id="aud" className="field" value={audience} onChange={(e) => setAudience(e.target.value)} /></div>
        <div>
          <div className="label flex justify-between"><span>Slides</span><span className="font-mono text-ink">{count}</span></div>
          <div className="pt-2">
            <ElasticSlider value={count} startingValue={1} maxValue={20} isStepped stepSize={1} onChange={(v) => setCount(Math.round(v))}
              valuePosition="none" leftIcon={<span className="font-mono text-[11px] text-mute">1</span>} rightIcon={<span className="font-mono text-[11px] text-mute">20</span>} trackColor="#e8e2d5" rangeColor="#151311" thumbColor="#ff4f1f" ariaLabel="Number of slides" className="!w-full" />
          </div>
        </div>
      </div>
      <details className="group mt-4">
        <summary className="cursor-pointer font-mono text-[11.5px] uppercase tracking-wider text-mute hover:text-ink">+ Notes for the writer</summary>
        <textarea className="field mt-2 min-h-[70px] resize-none" placeholder="Points to cover, examples to use, things to avoid…" value={notes} onChange={(e) => setNotes(e.target.value)} maxLength={1500} />
      </details>

      <div className="mt-6 flex flex-wrap items-center gap-4">
        <Magnet padding={40} magnetStrength={6} disabled={!topic.trim() || busy}>
          <ClickSpark sparkColor={['#ff4f1f', '#151311']} sparkCount={9} sparkRadius={28} shape="line">
            <button className="btn-signal btn-lg" disabled={!topic.trim() || busy || !writerReady} onClick={create}>
              {busy ? <Spinner /> : null} Draft the deck <ArrowRight className="size-4" />
            </button>
          </ClickSpark>
        </Magnet>
        {!writerReady && <p className="text-[12.5px] text-warn">Pick a writer first: <Link to="/models" className="underline">download Gemma</Link> or <Link to="/settings" className="underline">add an endpoint</Link>.</p>}
      </div>
      {job && <JobRun job={job} className="mt-6" />}
    </Card>
  )
}

export function UploadCard() {
  const [over, setOver] = useState(false)
  const [busy, setBusy] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  const notify = useToast(); const { refresh } = useData()

  const send = async (f?: File | null) => {
    if (!f) return
    if (!/\.pptx$/i.test(f.name)) { notify('Save it as .pptx first', 'Old .ppt, .pptm, .odp, PDF and Google Slides files are not accepted. Open it in PowerPoint and choose Save As → .pptx.', 'error'); return }
    setBusy(true)
    try { const p = await api.upload(f); await refresh(); navigate(`/studio/${encodeURIComponent(p.id)}`) }
    catch (e: any) { notify('Could not open the file', e.message, 'error') }
    finally { setBusy(false) }
  }

  return (
    <Card>
      <div className="mb-6 flex items-baseline justify-between">
        <p className="tag"><span className="text-signal">B</span> — From your deck</p>
        <p className="font-mono text-[11px] text-mute">.pptx · up to 300 MB</p>
      </div>
      <h3 className="headline mb-5 text-[30px] leading-[1.02]">Bring a deck.<br /><span className="text-mute">Keep every pixel.</span></h3>
      <div
        role="button" tabIndex={0}
        onClick={() => input.current?.click()} onKeyDown={(e) => e.key === 'Enter' && input.current?.click()}
        onDragOver={(e) => { e.preventDefault(); setOver(true) }} onDragLeave={() => setOver(false)}
        onDrop={(e) => { e.preventDefault(); setOver(false); send(e.dataTransfer.files?.[0]) }}
        className={cn('flex min-h-[262px] cursor-pointer flex-col items-center justify-center gap-4 rounded-[14px] border border-dashed transition',
          over ? 'border-signal bg-signal-soft/60' : 'border-rule-2 hover:border-ink/40 hover:bg-tape/40')}
      >
        {busy ? <><Spinner className="size-6" /><span className="text-sm text-ink-2">Reading slides…</span></> : (
          <>
            <div className="pointer-events-none">
              <Folder open={over} size={1.1} color="#151311" paperColor="#fbf9f4" theme="light" variant="solid" intro={false}
                items={['Notes', 'Slides', 'Script']} />
            </div>
            <div className="text-center">
              <p className="text-[15px]">Drop a <span className="font-mono">.pptx</span> here, or <span className="underline decoration-signal decoration-2 underline-offset-4">browse</span></p>
              <p className="mt-1 text-[12.5px] text-mute">Speaker notes become scripts. The original file is never changed.</p>
            </div>
          </>
        )}
      </div>
      <input ref={input} type="file" accept=".pptx,application/vnd.openxmlformats-officedocument.presentationml.presentation" hidden onChange={(e) => send(e.target.files?.[0])} />
    </Card>
  )
}
