import { AlertTriangle, ArrowDown, ArrowLeft, ArrowUp, Check, Clapperboard, Download, EyeOff, Mic2, PenLine, Plus, RefreshCw, Trash2, Volume2, VolumeX, Wand2 } from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import ClickSpark from '@/components/reactbits/ClickSpark'
import ElasticSlider from '@/components/reactbits/ElasticSlider'
import Magnet from '@/components/reactbits/Magnet'
import ShinyText from '@/components/reactbits/ShinyText'
import { AlertDialog } from '@/components/ui/dialog'
import { Skeleton } from '@/components/ui/skeleton'
import { Switch } from '@/components/ui/switch'
import { TipsPanel } from '@/components/ui/tips-panel'
import { Tooltip } from '@/components/ui/tooltip'
import { AudioPlayer } from '@/components/app/AudioPlayer'
import { JobRun } from '@/components/app/JobRun'
import { Lamp, Spinner, Tape } from '@/components/app/Page'
import { api, type Project, type SlideStatus } from '@/lib/api'
import { useData } from '@/lib/data'
import { useJobs, useRunner } from '@/lib/jobs'
import { Link, navigate } from '@/lib/router'
import { useToast } from '@/lib/toast'
import { cn, DEVICE, PHONE } from '@/lib/utils'

const STATUS: Record<SlideStatus, { label: string; cls: string }> = {
  ready: { label: 'Narrated', cls: 'text-ok' },
  outdated: { label: 'Script changed', cls: 'text-warn' },
  none: { label: 'Needs audio', cls: 'text-ink-2' },
  silent: { label: 'Silent', cls: 'text-mute' },
  hidden: { label: 'Hidden', cls: 'text-mute' },
}

const words = (t: string) => t.trim().split(/\s+/).filter(Boolean).length

function Thumb({ pid, n, v, title, className }: { pid: string; n: number; v?: number; title?: string; className?: string }) {
  const [ok, setOk] = useState(true)
  useEffect(() => setOk(true), [v])
  return (
    <div className={cn('relative aspect-video overflow-hidden rounded-[10px] bg-tape [container-type:inline-size]', className)}>
      {ok ? <img src={api.url.thumb(pid, n, v)} alt={`Slide ${n}`} className="size-full object-cover" onError={() => setOk(false)} />
        : title ? <div className="flex size-full flex-col justify-between bg-ink p-[8%] text-paper"><span className="h-[5%] min-h-[3px] w-[18%] rounded-full bg-signal" /><span className="line-clamp-3 text-[clamp(10px,2.4cqw,22px)] font-[680] leading-tight tracking-tight">{title}</span></div>
        : <div className="grid size-full place-items-center"><Skeleton width="60%" height={8} /></div>}
    </div>
  )
}

export default function ProjectPage({ id }: { id: string }) {
  const [p, setP] = useState<Project | null>(null)
  const [err, setErr] = useState('')
  const [sel, setSel] = useState<string>('')
  const [draft, setDraft] = useState<Record<string, string>>({})
  const [saving, setSaving] = useState(false)
  const { jobs } = useJobs(); const run = useRunner(); const notify = useToast(); const { voices, settings, status, refresh } = useData()

  const [voice, setVoice] = useState('')
  const [engine, setEngine] = useState('turbo')
  const [takes, setTakes] = useState(1)
  const [pron, setPron] = useState('')
  const [pause, setPause] = useState(0.22)
  const [label, setLabel] = useState(true)
  const [video, setVideo] = useState(true)
  useEffect(() => { if (!voice && voices[0]) setVoice(voices[0].name) }, [voices, voice])
  useEffect(() => { if (settings) { setEngine(settings.voice.engine); setTakes(settings.voice.takes); setPause(settings.voice.pause); setLabel(settings.deck.label); setVideo(settings.deck.video) } }, [settings])

  const load = useCallback(async () => {
    try { const x = await api.project(id); setP(x); setSel((s) => s || x.slides.find((q) => !q.hidden)?.uid || x.slides[0]?.uid) }
    catch (e: any) { setErr(e.message) }
  }, [id])
  useEffect(() => { load() }, [load])

  const mine = jobs.filter((j) => j.project === id)
  const active = mine.find((j) => (j.state === 'running' || j.state === 'queued') && j.kind !== 'thumbs')
  const lastMain = mine.find((j) => j.kind !== 'thumbs')
  const thumbV = mine.find((j) => j.kind === 'thumbs' && j.state === 'done')?.result?.version as number | undefined
  const thumbsBusy = mine.some((j) => j.kind === 'thumbs' && j.state !== 'done' && j.state !== 'failed')
  const doneKey = mine.filter((j) => j.state === 'done' || j.state === 'failed').map((j) => j.id).join()
  useEffect(() => { if (doneKey) load() }, [doneKey, load])

  const timer = useRef<ReturnType<typeof setTimeout>>(undefined)
  const pending = useRef<Record<string, string>>({})
  const flush = useCallback(async () => {
    const body = pending.current; pending.current = {}
    if (!Object.keys(body).length) return
    setSaving(true)
    try { const x = await api.saveScripts(id, body); setP(x); setDraft((d) => { const n = { ...d }; for (const k of Object.keys(body)) if (n[k] === body[k]) delete n[k]; return n }) }
    catch (e: any) { notify('Could not save', e.message, 'error') }
    finally { setSaving(false) }
  }, [id, notify])
  const edit = (uid: string, text: string) => {
    setDraft((d) => ({ ...d, [uid]: text })); pending.current[uid] = text
    clearTimeout(timer.current); timer.current = setTimeout(flush, 700)
  }

  if (err) return <div className="sheet p-8"><p className="text-bad">{err}</p><Link to="/studio" className="btn-line mt-4">Back to Studio</Link></div>
  if (!p) return <div className="space-y-4"><Skeleton height={44} width="40%" /><Skeleton height={420} radius={18} /></div>

  const vis = p.slides.filter((s) => !s.hidden)
  const s = p.slides.find((x) => x.uid === sel) ?? p.slides[0]
  const script = draft[s.uid] ?? s.script
  const counts = p.slides.reduce((a, x) => ({ ...a, [x.status]: (a[x.status] ?? 0) + 1 }), {} as Record<string, number>)
  const need = (counts.none ?? 0) + (counts.outdated ?? 0)
  const total = vis.reduce((a, x) => a + (x.clip?.seconds ?? (x.script ? words(x.script) / 2.5 : 5)), 0)
  const engines = status?.models.filter((m) => m.kind === 'voice' && m.installed) ?? []
  const busy = !!active

  const writeScripts = async (overwrite: boolean, only?: string[]) => {
    await flush()
    try { await run(api.writeScripts(id, { overwrite, only })); notify('Scripts written', 'Read each one before narrating: they are AI-written.', 'ok') }
    catch (e: any) { notify('Writing failed', e.message, 'error') }
  }
  const narrate = async (opts: { only?: string[]; redo?: string[] } = {}) => {
    await flush()
    if (!voice) { notify('Choose a voice first', 'Create one on the Voices page.', 'error'); return }
    try {
      const r = await run<any>(api.narrate(id, { voice, engine, takes, pause, pronunciations: pron, label, video: video && !PHONE, ...opts }))
      if (r?.output) notify(r.output.ok ? 'Presentation ready' : 'Ready, with warnings', r.output.ok ? 'Every check passed. Download it on the right.' : r.output.problems.join(' '), r.output.ok ? 'ok' : 'error')
      refresh()
    } catch (e: any) { notify('Narration stopped', e.message, 'error') }
  }

  return (
    <div className="space-y-8">
      <header className="grid gap-6 border-b border-rule pb-7 lg:grid-cols-[1fr_auto] lg:items-end">
        <div className="min-w-0">
          <Link to="/studio" className="tag mb-4 inline-flex items-center gap-2 hover:text-ink"><ArrowLeft className="size-3" /> Studio · {p.source === 'topic' ? 'from a topic' : 'uploaded deck'}</Link>
          <h1 className="headline truncate text-[44px] leading-none md:text-[56px]">{p.name}</h1>
          <div className="mt-5 flex flex-wrap items-center gap-x-8 gap-y-3">
            <div><p className="tag mb-1">Running time</p><Tape seconds={total} size={22} /></div>
            <div><p className="tag mb-1">Slides</p><p className="font-mono text-[22px] leading-none">{p.slides.length}</p></div>
            <div><p className="tag mb-1">Narrated</p><p className="font-mono text-[22px] leading-none text-ok">{counts.ready ?? 0}</p></div>
            {counts.outdated ? <div><p className="tag mb-1">Changed</p><p className="font-mono text-[22px] leading-none text-warn">{counts.outdated}</p></div> : null}
            {saving && <span className="flex items-center gap-2 font-mono text-[11px] uppercase tracking-wider text-mute"><Spinner className="size-3" /> Saving</span>}
          </div>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button className="btn-line" onClick={() => writeScripts(false)} disabled={busy}><PenLine className="size-4" /> Write missing scripts</button>
          <AlertDialog trigger={<button className="btn-line" disabled={busy}><RefreshCw className="size-4" /> Rewrite all</button>}
            title="Rewrite every script?" description="Your edits are replaced with new AI-written scripts. Audio for changed slides will need to be made again." confirmLabel="Rewrite all" onConfirm={() => writeScripts(true)} />
          <AlertDialog trigger={<button className="btn-line btn-sq hover:text-bad" aria-label="Delete presentation"><Trash2 className="size-4" /></button>}
            title="Delete this presentation?" description={`Its scripts, audio and exported files are removed from this ${DEVICE}. Your original upload is not affected.`} confirmLabel="Delete" danger
            onConfirm={async () => { await api.deleteProject(id); await refresh(); navigate('/studio') }} />
        </div>
      </header>

      {p.source === 'topic' && <p className="flex items-center gap-2 rounded-[10px] bg-warn-soft px-4 py-2.5 text-[13px] text-warn"><AlertTriangle className="size-4 shrink-0" /> AI-written content. Check facts, numbers and names before you share the deck.</p>}

      <div className="grid gap-6 xl:grid-cols-[220px_1fr_340px]">
        {/* reel ---------------------------------------------------- */}
        <aside className="max-h-[calc(100vh-110px)] overflow-y-auto pr-1 xl:sticky xl:top-[88px]">
          <p className="tag mb-3">Reel · {p.slides.length}</p>
          <ol className="space-y-1">
            {p.slides.map((x) => (
              <li key={x.uid}>
                <button onClick={() => setSel(x.uid)} className={cn('group relative flex w-full gap-3 rounded-[12px] p-2 text-left transition', x.uid === s.uid ? 'bg-sheet shadow-[inset_0_0_0_1px_rgb(21_19_17/0.15)]' : 'hover:bg-sheet/60', x.hidden && 'opacity-45')}>
                  {x.uid === s.uid && <span className="absolute top-3 bottom-3 -left-[3px] w-[3px] rounded-full bg-signal" />}
                  <span className="w-5 shrink-0 pt-0.5 font-mono text-[11px] text-mute">{String(x.n).padStart(2, '0')}</span>
                  <span className="min-w-0 flex-1">
                    <Thumb pid={id} n={x.n} v={thumbV} title={x.title} />
                    <span className="mt-1.5 line-clamp-1 block text-[12.5px] leading-tight">{x.title}</span>
                    <span className={cn('mt-1 flex items-center gap-1.5 font-mono text-[10px] uppercase tracking-wider', STATUS[x.status].cls)}>
                      <Lamp state={x.status} />{STATUS[x.status].label}{x.review.length > 0 && <AlertTriangle className="size-3 text-warn" />}
                    </span>
                  </span>
                </button>
              </li>
            ))}
          </ol>
          {thumbsBusy && <p className="mt-2 px-2 font-mono text-[10.5px] uppercase tracking-wider text-mute"><ShinyText text="Drawing previews…" color="#8a847a" shineColor="#151311" speed={2} /></p>}
        </aside>

        {/* editor --------------------------------------------------- */}
        <section className="min-w-0 space-y-6">
          <div className="sheet p-2"><Thumb pid={id} n={s.n} v={thumbV} title={s.title} className="rounded-[12px]" /></div>
          <div className="sheet p-6">
            <div className="mb-4 flex flex-wrap items-start justify-between gap-3">
              <div className="min-w-0">
                <p className="tag mb-1.5">Slide {String(s.n).padStart(2, '0')} · <span className={STATUS[s.status].cls}>{STATUS[s.status].label}</span></p>
                <h2 className="text-[22px] font-[660] leading-tight tracking-tight">{s.title}</h2>
              </div>
              <span className="font-mono text-[11.5px] text-mute">{words(script)} WORDS · ≈ {Math.round(words(script) / 2.5)} S</span>
            </div>
            {s.hidden ? (
              <p className="flex items-center gap-2 text-[13.5px] text-mute"><EyeOff className="size-4" /> Hidden slide: skipped and kept hidden in the output.</p>
            ) : (
              <>
                <label className="label" htmlFor="script">Script · spoken exactly as written, also saved to the speaker notes</label>
                <textarea id="script" className="field min-h-[220px] resize-y text-[16px] leading-[1.65]" value={script} placeholder="Leave empty to keep this slide silent for a few seconds." onChange={(e) => edit(s.uid, e.target.value)} />
                {(s.review.length > 0 || s.warn.length > 0) && (
                  <div className="mt-3 flex flex-wrap gap-2">
                    {s.review.map((r) => <span key={r} className="pill !border-warn/40 !text-warn"><AlertTriangle className="size-3" />{r}</span>)}
                    {s.warn.map((w) => <span key={w} className="pill">This slide {w}</span>)}
                  </div>
                )}
                {words(script) > 300 && <p className="mt-2 text-[12.5px] text-warn">Over two minutes of speech. Consider splitting this slide.</p>}
                <div className="mt-5 flex flex-wrap items-center gap-2">
                  <button className="btn-ink" disabled={busy || !script.trim()} onClick={() => narrate({ only: [s.uid], ...(s.status === 'ready' ? { redo: [s.uid] } : {}) })}>
                    <Mic2 className="size-4" /> {s.status === 'ready' ? 'Record again' : 'Narrate this slide'}
                  </button>
                  <button className="btn-text" disabled={busy} onClick={() => writeScripts(true, [s.uid])}><Wand2 className="size-4" /> Rewrite with AI</button>
                </div>
              </>
            )}
            {s.clip && s.status !== 'silent' && (
              <div className="mt-6 border-t border-rule pt-5">
                <AudioPlayer key={s.audio_version} src={api.url.slideAudio(id, s.uid, s.audio_version)} tone={s.status === 'outdated' ? 'warn' : 'ok'}
                  label={s.status === 'outdated' ? 'Older take · the script has changed since' : 'Take'}
                  meta={<>MATCH {s.clip.match.toFixed(2)} · {(s.clip.word_errors * 100).toFixed(0)}% WER{!s.clip.ok && <span className="text-warn"> · LISTEN</span>}</>} />
              </div>
            )}
          </div>
          {p.source === 'topic' && <OutlineEditor p={p} onSaved={(x) => setP(x)} disabled={busy} />}
          {p.source === 'file' && s.text && (
            <details className="sheet p-5"><summary className="tag cursor-pointer hover:text-ink">Text on this slide</summary><pre className="mt-3 whitespace-pre-wrap font-sans text-[13.5px] text-ink-2">{s.text}</pre></details>
          )}
        </section>

        {/* desk ----------------------------------------------------- */}
        <aside className="space-y-5 xl:sticky xl:top-[88px] xl:self-start">
          <div className="overflow-hidden rounded-[18px] bg-ink text-paper">
            <div className="flex items-center justify-between border-b border-white/10 px-5 py-3.5">
              <p className="tag text-paper/50">Mixing desk</p>
              <span className={cn('flex items-center gap-1.5 font-mono text-[11px] uppercase tracking-wider', busy ? 'text-signal' : 'text-paper/40')}><span className={cn('lamp', busy ? 'animate-lamp bg-signal' : 'bg-paper/30')} />{busy ? 'On air' : 'Standby'}</span>
            </div>
            <div className="space-y-4 p-5 [&_.field]:border-white/15 [&_.field]:bg-white/[0.06] [&_.field]:text-paper [&_.label]:text-paper/50">
              {voices.length === 0 ? (
                <p className="text-[13px] text-signal">No voice yet. <Link to="/voices" className="underline">Create one</Link> first.</p>
              ) : (
                <div><label className="label">Voice</label><select className="field" value={voice} onChange={(e) => setVoice(e.target.value)}>{voices.map((v) => <option key={v.name}>{v.name}</option>)}</select></div>
              )}
              <div className="grid grid-cols-2 gap-3">
                <div><label className="label">Model</label>
                  <select className="field" value={engine} onChange={(e) => setEngine(e.target.value)}>
                    {engines.length ? engines.map((m) => <option key={m.key} value={m.key}>{m.key === 'turbo' ? 'Turbo' : m.key === 'nano' ? 'Nano' : m.key}</option>) : <option value="">Download one</option>}
                  </select></div>
                <div><label className="label">Takes</label>
                  <select className="field" value={takes} onChange={(e) => setTakes(Number(e.target.value))}>{[1, 2, 3].map((n) => <option key={n} value={n}>{n}{n === 1 ? ' · fast' : ' · closest'}</option>)}</select></div>
              </div>
              <div>
                <div className="label flex justify-between"><span>Longest pause</span><span className="font-mono text-paper">{pause.toFixed(2)} s</span></div>
                <div className="pt-1"><ElasticSlider value={Math.round(pause * 100)} startingValue={10} maxValue={80} isStepped stepSize={2} valuePosition="none" leftIcon={null} rightIcon={null}
                  onChange={(v) => setPause(Math.round(v) / 100)} trackColor="rgba(255,255,255,0.14)" rangeColor="#f2eee5" thumbColor="#ff4f1f" ariaLabel="Longest pause" className="!w-full" /></div>
              </div>
              <details>
                <summary className="cursor-pointer font-mono text-[11px] uppercase tracking-wider text-paper/50 hover:text-paper">+ More</summary>
                <div className="mt-3 space-y-3">
                  <div><label className="label">Pronunciations, one per line</label><textarea className="field min-h-[64px] resize-none font-mono text-[12px]" placeholder="Mukilan = Moo-ki-lan" value={pron} onChange={(e) => setPron(e.target.value)} /></div>
                  <div className="rounded-[10px] bg-paper p-3 text-ink">
                    <Switch label="“AI-generated narration” label" checked={label} onChange={(e) => setLabel(e.target.checked)} size="sm" />
                    {!PHONE && <><div className="h-2" />
                    <Switch label="Also make an MP4" checked={video} onChange={(e) => setVideo(e.target.checked)} size="sm" /></>}
                  </div>
                </div>
              </details>
              <p className="border-t border-white/10 pt-4 text-[13px] text-paper/70">
                {need ? <><span className="font-mono text-paper">{need}</span> slide{need > 1 ? 's' : ''} need audio. Finished takes are reused.</> : counts.ready ? <span className="flex items-center gap-1.5 text-[#7fd1a8]"><Check className="size-3.5" /> Every script has a take.</span> : 'Write scripts first.'}
              </p>
              <Magnet padding={40} magnetStrength={8} disabled={busy}>
                <ClickSpark sparkColor={['#ff4f1f', '#f2eee5']} sparkCount={12} sparkRadius={34} shape="line">
                  <button className="btn-signal btn-lg w-full" disabled={busy || !voice || !engines.length || !vis.some((x) => x.script.trim())} onClick={() => narrate()}>
                    {busy ? <ShinyText text="Recording…" color="#ffffff" shineColor="#151311" speed={2} /> : <><span className="size-2.5 rounded-full bg-white" /> Record the presentation</>}
                  </button>
                </ClickSpark>
              </Magnet>
            </div>
          </div>

          {lastMain && (lastMain.state !== 'done' || lastMain.kind !== 'narrate') && (
            <div className="sheet p-5"><p className="mb-3 text-[14px] font-[600]">{lastMain.title}</p><JobRun job={lastMain} /></div>
          )}

          {p.output && <OutputPanel p={p} />}
        </aside>
      </div>
    </div>
  )
}

function OutputPanel({ p }: { p: Project }) {
  const o = p.output!
  const stale = p.slides.some((s) => s.status === 'outdated' || s.status === 'none')
  return (
    <div className="sheet animate-rise overflow-hidden">
      {o.mp4 && <video src={`${api.url.download(p.id, 'mp4')}?v=${o.made}`} controls className="aspect-video w-full bg-ink" preload="metadata" />}
      <div className="space-y-4 p-5">
        <div className="flex items-center justify-between">
          <p className="tag">Master</p>
          <span className={cn('flex items-center gap-1.5 font-mono text-[11px] uppercase tracking-wider', o.ok ? 'text-ok' : 'text-warn')}><span className={cn('lamp', o.ok ? 'bg-ok' : 'bg-warn')} />{o.ok ? 'All checks passed' : 'Check warnings'}</span>
        </div>
        <div className="grid grid-cols-2 gap-2">
          <a className="btn-ink" href={api.url.download(p.id, 'pptx')} download><Download className="size-4" /> .pptx</a>
          {o.mp4 ? <a className="btn-line" href={api.url.download(p.id, 'mp4')} download><Clapperboard className="size-4" /> .mp4</a> : <span className="btn-line opacity-40">No MP4</span>}
        </div>
        <ul className="space-y-1.5 text-[13px] text-ink-2">
          <li className="flex gap-2"><Volume2 className="size-3.5 shrink-0 translate-y-0.5 text-ok" />{o.slides} narrated slides, {Math.floor(o.seconds / 60)}:{String(Math.round(o.seconds % 60)).padStart(2, '0')} total, built in {o.took.toFixed(0)} s.</li>
          {o.silent.length > 0 && <li className="flex gap-2"><VolumeX className="size-3.5 shrink-0 translate-y-0.5 text-mute" />Silent: slide {o.silent.join(', ')}.</li>}
          {o.problems.map((x) => <li key={x} className="flex gap-2 text-warn"><AlertTriangle className="size-3.5 shrink-0 translate-y-0.5" />{x}</li>)}
          {o.note && <li className="text-mute">{o.note}</li>}
        </ul>
        {stale && <p className="text-[12.5px] text-warn">Scripts changed since this export. Record again to update it.</p>}
        <TipsPanel title="Playing it" tips={[
          { id: 'pv', title: 'Protected View', description: 'If audio does not play after downloading, choose Enable Editing in PowerPoint.', action: 'Got it' },
          { id: 'run', title: 'Start the show', description: 'Press F5. Slides advance by themselves when each narration ends.', action: 'Got it' },
          { id: 'compat', title: 'Other apps', description: 'Timing is tested in desktop PowerPoint. Keynote, Google Slides and the web may ignore it, so use the MP4 there.', action: 'Got it' },
        ]} />
      </div>
    </div>
  )
}

type OL = { uid?: string; title: string; bullets: string[]; code?: string }
function OutlineEditor({ p, onSaved, disabled }: { p: Project; onSaved: (p: Project) => void; disabled?: boolean }) {
  const [open, setOpen] = useState(false)
  const [title, setTitle] = useState(p.outline?.title ?? p.name)
  const [rows, setRows] = useState<OL[]>(() => p.outline?.slides.map((s) => ({ ...s })) ?? [])
  const [busy, setBusy] = useState(false)
  const notify = useToast()
  const dirty = useMemo(() => JSON.stringify([title, rows]) !== JSON.stringify([p.outline?.title, p.outline?.slides]), [title, rows, p.outline])
  useEffect(() => { setTitle(p.outline?.title ?? p.name); setRows(p.outline?.slides.map((s) => ({ ...s })) ?? []) }, [p.outline, p.name])
  const set = (i: number, v: Partial<OL>) => setRows((r) => r.map((x, j) => (j === i ? { ...x, ...v } : x)))
  const move = (i: number, d: number) => setRows((r) => { const n = [...r]; const [x] = n.splice(i, 1); n.splice(i + d, 0, x); return n })
  const save = async () => {
    setBusy(true)
    try { onSaved(await api.saveOutline(p.id, title, rows)); notify('Slides updated', 'Scripts and audio followed their slides. New slides need a script.', 'ok') }
    catch (e: any) { notify('Could not update slides', e.message, 'error') } finally { setBusy(false) }
  }
  return (
    <div className="sheet p-6">
      <button className="flex w-full items-center justify-between" onClick={() => setOpen((o) => !o)}>
        <span className="text-[16px] font-[640]">Edit slide content</span>
        <span className="tag">{open ? 'Close' : 'Titles · bullets · order'}</span>
      </button>
      {open && (
        <div className="mt-5 space-y-3">
          <div><label className="label">Deck title</label><input className="field" value={title} onChange={(e) => setTitle(e.target.value)} /></div>
          {rows.map((r, i) => (
            <div key={r.uid ?? i} className="rounded-[12px] border border-rule bg-paper p-3">
              <div className="flex items-center gap-2">
                <span className="w-6 font-mono text-[11px] text-mute">{String(i + 2).padStart(2, '0')}</span>
                <input className="field h-9 py-1" value={r.title} onChange={(e) => set(i, { title: e.target.value })} />
                <Tooltip content="Move up"><button className="btn-text btn-sq" disabled={i === 0} onClick={() => move(i, -1)}><ArrowUp className="size-3.5" /></button></Tooltip>
                <Tooltip content="Move down"><button className="btn-text btn-sq" disabled={i === rows.length - 1} onClick={() => move(i, 1)}><ArrowDown className="size-3.5" /></button></Tooltip>
                <Tooltip content="Delete slide"><button className="btn-text btn-sq hover:text-bad" disabled={rows.length < 2} onClick={() => setRows((x) => x.filter((_, j) => j !== i))}><Trash2 className="size-3.5" /></button></Tooltip>
              </div>
              <textarea className="field mt-2 min-h-[64px] resize-none text-[13.5px]" value={r.bullets.join('\n')} placeholder="One bullet per line" onChange={(e) => set(i, { bullets: e.target.value.split('\n') })} />
            </div>
          ))}
          <div className="flex items-center gap-2">
            <button className="btn-line" disabled={rows.length >= 30} onClick={() => setRows((x) => [...x, { title: 'New slide', bullets: [''] }])}><Plus className="size-4" /> Add slide</button>
            <button className="btn-ink ml-auto" disabled={!dirty || busy || disabled} onClick={save}>{busy && <Spinner />} Apply changes</button>
          </div>
        </div>
      )}
    </div>
  )
}
