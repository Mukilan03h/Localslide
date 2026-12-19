import { ArrowRight, Eye, Plus, RefreshCw, Trash2 } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import ClickSpark from '@/components/reactbits/ClickSpark'
import Counter from '@/components/reactbits/Counter'
import DecryptedText from '@/components/reactbits/DecryptedText'
import FadeContent from '@/components/reactbits/FadeContent'
import Stepper, { Step } from '@/components/reactbits/Stepper'
import { AlertDialog } from '@/components/ui/dialog'
import { EmptyState } from '@/components/ui/empty-state'
import { SegmentedControl } from '@/components/ui/segmented-control'
import { AudioPlayer } from '@/components/app/AudioPlayer'
import { JobRun } from '@/components/app/JobRun'
import { Meter, PageHeader, Section, Spinner } from '@/components/app/Page'
import { Recorder, type Take } from '@/components/app/Recorder'
import { api, type Draft, type Voice } from '@/lib/api'
import { useData } from '@/lib/data'
import { useJob, useRunner } from '@/lib/jobs'
import { Link } from '@/lib/router'
import { useToast } from '@/lib/toast'
import { cn, DEVICE } from '@/lib/utils'

const PASSAGE = `When the sunlight strikes raindrops in the air, they act as a prism and form a rainbow. The rainbow is a division of white light into many beautiful colours. These take the shape of a long round arch, with its path high above, and its two ends apparently beyond the horizon. Today we will look at why this happens, step by step, and what it tells us about light.`

const LEVELS = [
  { value: 'auto', label: 'Auto' }, { value: 'off', label: 'Off' }, { value: 'light', label: 'Light' },
  { value: 'standard', label: 'Standard' }, { value: 'strong', label: 'Strong' },
]

function Note({ tone, children }: { tone: 'bad' | 'warn'; children: React.ReactNode }) {
  return <p className={cn('rounded-[10px] px-3.5 py-2.5 text-[13px]', tone === 'bad' ? 'bg-signal-soft text-bad' : 'bg-warn-soft text-warn')}>{children}</p>
}

function NewVoice({ onDone }: { onDone: () => void }) {
  const [step, setStep] = useState(1)
  const [take, setTake] = useState<Take | null>(null)
  const [draft, setDraft] = useState<Draft | null>(null)
  const [level, setLevel] = useState('auto')
  const [use, setUse] = useState<'cleaned' | 'original'>('cleaned')
  const [busy, setBusy] = useState(false)
  const [name, setName] = useState('')
  const [line, setLine] = useState('')
  const [consent, setConsent] = useState<Take | null>(null)
  const [adult, setAdult] = useState(false)
  const [previewJob, setPreviewJob] = useState<string | null>(null)
  const [voiceName, setVoiceName] = useState('')
  const pj = useJob(previewJob)
  const notify = useToast(); const { refresh, voices } = useData()
  const [version, setVersion] = useState(0)

  useEffect(() => { api.consentLine().then((r) => setLine(r.line)).catch(() => {}) }, [])

  const clean = async () => {
    if (!take) return
    setBusy(true)
    try { setDraft(await api.draft(take.blob, take.name, level)); setStep(2); setVersion((v) => v + 1) }
    catch (e: any) { notify('Could not read the recording', e.message, 'error') }
    finally { setBusy(false) }
  }
  const reclean = async (lv: string) => {
    setLevel(lv); if (!draft) return
    setBusy(true)
    try { setDraft(await api.reclean(draft.id, lv)); setVersion((v) => v + 1) }
    catch (e: any) { notify('Could not clean again', e.message, 'error') }
    finally { setBusy(false) }
  }
  const save = async () => {
    if (!draft || !consent) return
    setBusy(true)
    try {
      const r = await api.createVoice({ name, draft_id: draft.id, use, line, adult, consent: consent.blob, consentName: consent.name })
      setVoiceName(r.voice.name); setPreviewJob(r.preview_job?.id ?? null); setStep(4); refresh()
      r.warnings.forEach((w) => notify('Voice saved, with a tip', w, 'info'))
    } catch (e: any) {
      notify('Voice not saved', e.message, 'error')
      if (/consent sentence/.test(e.message)) setConsent(null)
    } finally { setBusy(false) }
  }

  const rep = draft?.report
  const v = voices.find((x) => x.name === voiceName)
  const gain = rep ? Math.max(0, Math.round(rep.snr_after - rep.snr_before)) : 0

  return (
    <div className="sheet p-2 md:p-3">
      <Stepper step={step} onStepChange={setStep} showFooter={false} linear disableStepIndicators theme="light" accentColor="#ff4f1f" frame={false}
        transition="slide" indicator="numbers" contentClassName="px-4 pb-6 md:px-6">
        {/* 1 — record ---------------------------------------------- */}
        <Step title="Record" description="30–60 s">
          <div className="grid grid-cols-[minmax(0,1fr)] gap-8 pt-4 lg:grid-cols-[minmax(0,1fr)_380px]">
            <div className="space-y-5">
              <div>
                <h3 className="headline text-[28px] leading-tight">Read the passage in your teaching voice.</h3>
                <p className="mt-2 text-[14px] text-ink-2">Any room will do: background noise is removed in the next step. Keep the same energy throughout, about a hand-span from the microphone.</p>
              </div>
              <Recorder take={take} onTake={setTake} minSeconds={10} idealSeconds={[30, 60]} hint="Or upload a WAV, MP3 or M4A you already have." />
              <div className="flex items-center gap-3">
                <button className="btn-ink btn-lg" disabled={!take || take.seconds < 5 || busy} onClick={clean}>
                  {busy && <Spinner />} Remove noise and check <ArrowRight className="size-4" />
                </button>
                {busy && <span className="font-mono text-[11.5px] uppercase tracking-wider text-mute">Cleaning…</span>}
              </div>
            </div>
            <div className="rounded-[14px] bg-ink p-6 text-paper">
              <p className="tag mb-4 text-paper/50">Read this aloud</p>
              <p className="text-[19px] leading-[1.55] font-[440]">{PASSAGE}</p>
            </div>
          </div>
        </Step>

        {/* 2 — clean ---------------------------------------------- */}
        <Step title="Clean" description="before / after">
          {draft && rep && (
            <div className="space-y-6 pt-4">
              <div className="flex flex-wrap items-end justify-between gap-4">
                <div>
                  <h3 className="headline text-[28px] leading-tight">Hear the difference.</h3>
                  <p className="mt-2 max-w-[560px] text-[14px] text-ink-2">The clone copies whatever it hears, so a cleaner sample gives cleaner narration. Pick the one that sounds most like you.</p>
                </div>
                <SegmentedControl options={LEVELS} value={level} onChange={reclean} size="sm" disabled={busy} />
              </div>

              <div className="grid grid-cols-[minmax(0,1fr)] overflow-hidden rounded-[16px] border border-rule md:grid-cols-[260px_minmax(0,1fr)]">
                <div className="flex flex-col justify-between bg-ink p-6 text-paper">
                  <p className="tag text-paper/50">Noise removed</p>
                  <div className="my-4 flex items-baseline gap-1 font-mono">
                    <span className="text-[30px] text-signal">+</span>
                    <Counter key={version} value={gain} minDigits={2} fontSize={64} fontWeight={500} textColor="#f2eee5" tabular />
                    <span className="text-[18px] text-paper/60">dB</span>
                  </div>
                  <p className="font-mono text-[11.5px] leading-relaxed text-paper/60">
                    <DecryptedText key={`m${version}`} text={`${rep.method.toUpperCase()} · ${rep.level.toUpperCase()}`} animateOn="view" sequential speed={35} encryptedClassName="text-signal" /><br />
                    {rep.seconds_out.toFixed(0)} s kept of {rep.seconds_in.toFixed(0)} s
                  </p>
                </div>
                <div className="space-y-5 bg-sheet p-6">
                  <Meter label="Signal to noise · before" value={rep.snr_before} max={50} fmt={(x) => `${x.toFixed(1)} dB`} tone="warn" />
                  <Meter label="Signal to noise · after" value={rep.snr_after} max={50} fmt={(x) => `${x.toFixed(1)} dB`} tone="ok" />
                  <div className="grid gap-3 pt-1 md:grid-cols-2">
                    {(['original', 'cleaned'] as const).map((k) => (
                      <button key={k} onClick={() => setUse(k)} className={cn('relative rounded-[12px] border p-3 text-left transition', use === k ? 'border-ink bg-paper' : 'border-rule hover:border-rule-2')}>
                        {busy && k === 'cleaned' && <div className="absolute inset-0 z-10 grid place-items-center rounded-[12px] bg-sheet/80"><Spinner /></div>}
                        <div className="mb-2 flex items-center justify-between">
                          <span className="flex items-center gap-2 text-[13px] font-[600]"><span className={cn('grid size-4 place-items-center rounded-full border', use === k ? 'border-signal' : 'border-rule-2')}>{use === k && <span className="size-2 rounded-full bg-signal" />}</span>{k === 'original' ? 'Original' : 'Cleaned'}</span>
                          <span className="font-mono text-[11px] text-mute">{(k === 'original' ? rep.snr_before : rep.snr_after).toFixed(0)} dB</span>
                        </div>
                        <div onClick={(e) => e.stopPropagation()}>
                          <AudioPlayer bare key={`${k}${version}`} src={api.url.draft(draft.id, k) + `?v=${version}`} tone={k === 'original' ? 'mute' : 'signal'} bars={48} />
                        </div>
                      </button>
                    ))}
                  </div>
                </div>
              </div>
              {rep.note && <p className="text-[13px] text-ink-2">{rep.note}</p>}
              {draft.problems.map((p) => <Note key={p} tone="bad">{p}</Note>)}
              {draft.warnings.map((w) => <Note key={w} tone="warn">{w}</Note>)}

              <div className="flex flex-wrap items-center gap-3">
                <button className="btn-ink btn-lg" disabled={draft.problems.length > 0 || busy} onClick={() => setStep(3)}>Use {use} sample <ArrowRight className="size-4" /></button>
                <button className="btn-text" onClick={() => { setStep(1); setTake(null); setDraft(null) }}>Record again</button>
              </div>
            </div>
          )}
        </Step>

        {/* 3 — consent ---------------------------------------------- */}
        <Step title="Consent" description="same voice, live">
          <div className="grid grid-cols-[minmax(0,1fr)] gap-8 pt-4 lg:grid-cols-2">
            <div className="space-y-4">
              <h3 className="headline text-[28px] leading-tight">Say it, so it’s yours.</h3>
              <p className="text-[14px] text-ink-2">The same person reads this sentence live. It’s checked word by word and against the sample, so nobody can clone a voice from a clip found online.</p>
              <div className="rounded-[14px] border-l-4 border-signal bg-paper p-5">
                <p className="text-[22px] leading-snug font-[560] tracking-tight">“{line}”</p>
                <button className="btn-text mt-3 h-7 text-[12px]" onClick={() => api.consentLine().then((r) => { setLine(r.line); setConsent(null) })}><RefreshCw className="size-3" /> New code words</button>
              </div>
              <Recorder take={consent} onTake={setConsent} allowUpload={false} compact hint="Read the sentence above aloud, clearly." />
            </div>
            <div className="space-y-4">
              <div><label className="label" htmlFor="vn">Voice name</label><input id="vn" className="field" placeholder="e.g. Lecture voice" maxLength={40} value={name} onChange={(e) => setName(e.target.value)} /></div>
              <label className="flex cursor-pointer items-start gap-3 rounded-[12px] border border-rule p-4 text-[13.5px] text-ink-2 hover:bg-paper">
                <input type="checkbox" className="mt-0.5 size-4 accent-[#ff4f1f]" checked={adult} onChange={(e) => setAdult(e.target.checked)} />
                The speaker is 18 or older, agrees to this voice being copied, and is making these recordings themselves.
              </label>
              <p className="text-[12.5px] text-mute">Stored on this {DEVICE} only: who consented, when, and the recording. Deleting the voice erases it and every clip made with it.</p>
              <div className="flex items-center gap-3 pt-2">
                <ClickSpark sparkColor={['#ff4f1f', '#151311']} sparkCount={10} sparkRadius={30} shape="line">
                  <button className="btn-signal btn-lg" onClick={save} disabled={!name.trim() || !consent || !adult || busy}>{busy && <Spinner />} Save voice and make samples</button>
                </ClickSpark>
                <button className="btn-text" onClick={() => setStep(2)}>Back</button>
              </div>
            </div>
          </div>
        </Step>

        {/* 4 — samples ---------------------------------------------- */}
        <Step title="Samples" description="hear the clone">
          <div className="space-y-5 pt-4">
            <div>
              <p className="tag mb-2 text-ok">Saved</p>
              <h3 className="headline text-[28px] leading-tight">“{voiceName}” is on file.</h3>
              <p className="mt-2 text-[14px] text-ink-2">Three sample clips are being spoken in your cloned voice, so you can judge it before making a deck.</p>
            </div>
            {pj && pj.state !== 'done' && <JobRun job={pj} />}
            {!previewJob && <Note tone="warn">Download a voice model on the <Link to="/models" className="underline">Models</Link> page to hear samples.</Note>}
            {pj?.state === 'done' && v && <PreviewList voice={v} />}
            <button className="btn-ink" onClick={onDone}>Done</button>
          </div>
        </Step>
      </Stepper>
    </div>
  )
}

function PreviewList({ voice, stamp }: { voice: Voice; stamp?: string }) {
  if (!voice.previews?.length) return <p className="text-[13px] text-mute">No sample clips yet.</p>
  return (
    <div className="divide-y divide-rule rounded-[12px] border border-rule bg-sheet">
      {voice.previews.map((p) => (
        <AudioPlayer bare className="px-3 py-2.5" key={p.n} src={api.url.preview(voice.name, p.n, stamp ?? String(p.match))} label={<span>“{p.text}”</span>}
          meta={<span className={p.match >= 0.6 ? 'text-ok' : 'text-warn'}>MATCH {p.match.toFixed(2)}</span>} tone="ink" />
      ))}
    </div>
  )
}

function VoiceCard({ v, index }: { v: Voice; index: number }) {
  const [jobId, setJobId] = useState<string | null>(null)
  const job = useJob(jobId)
  const notify = useToast(); const { refresh } = useData(); const run = useRunner()
  const [stamp, setStamp] = useState('')
  const regen = async () => {
    try { await run(api.previews(v.name), (j) => setJobId(j.id)); await refresh(); setStamp(String(Date.now())) }
    catch (e: any) { notify('Samples failed', e.message, 'error') }
  }
  const avg = v.previews?.length ? v.previews.reduce((a, p) => a + p.match, 0) / v.previews.length : null
  return (
    <FadeContent duration={0.6}>
      <article className="sheet grid overflow-hidden lg:grid-cols-[300px_1fr]">
        <div className="flex flex-col justify-between gap-8 border-b border-rule bg-paper p-6 lg:border-r lg:border-b-0">
          <div>
            <p className="tag mb-3">Voice {String(index + 1).padStart(2, '0')}</p>
            <h3 className="headline text-[32px] leading-none break-words">{v.name}</h3>
            <p className="mt-3 font-mono text-[11.5px] text-mute">{v.seconds.toFixed(0)} S SAMPLE · CONSENT {v.consent.at}</p>
          </div>
          <dl className="grid grid-cols-2 gap-4">
            <div><dt className="tag">Noise cut</dt><dd className="mt-1 font-mono text-[22px]">{v.cleaned && v.cleaning ? `−${Math.max(0, v.cleaning.snr_after - v.cleaning.snr_before).toFixed(0)}` : '—'}<span className="text-[12px] text-mute"> dB</span></dd></div>
            <div><dt className="tag">Likeness</dt><dd className={cn('mt-1 font-mono text-[22px]', avg !== null && avg < 0.6 && 'text-warn')}>{avg !== null ? avg.toFixed(2) : '—'}</dd></div>
          </dl>
          <div className="space-y-2">
            <AudioPlayer src={api.url.voice(v.name, 'sample')} label={v.cleaned ? 'Cleaned reference' : 'Reference'} tone="ink" bars={40} />
            {v.has_original && <AudioPlayer src={api.url.voice(v.name, 'original')} label="As recorded" tone="mute" bars={40} />}
          </div>
        </div>
        <div className="p-6">
          <div className="mb-4 flex items-center justify-between gap-3">
            <p className="tag">Sample clips · cloned voice</p>
            <div className="flex items-center gap-1">
              <button className="btn-text h-8 text-[12.5px]" onClick={regen} disabled={job?.state === 'running' || job?.state === 'queued'}><RefreshCw className="size-3.5" /> New samples</button>
              <AlertDialog
                trigger={<button className="btn-text h-8 hover:text-bad" aria-label="Delete voice"><Trash2 className="size-4" /></button>}
                title={`Delete “${v.name}”?`} description={`The recording, consent and every narration clip made with this voice are erased from this ${DEVICE}. Presentations already downloaded cannot be recalled.`}
                confirmLabel="Delete voice" danger
                onConfirm={async () => { const r = await api.deleteVoice(v.name); notify('Voice deleted', `${r.clips_removed} narration clips were removed too.`, 'ok'); refresh() }}
              />
            </div>
          </div>
          {job && job.state !== 'done' ? <JobRun job={job} compact /> : <PreviewList voice={v} stamp={stamp || undefined} />}
        </div>
      </article>
    </FadeContent>
  )
}

function Compare() {
  const { voices } = useData()
  const [voice, setVoice] = useState('')
  const [text, setText] = useState('Hello all! In this program, the condition is false, so the first block is skipped. The else block runs and prints the word fail.')
  const [other, setOther] = useState<File | null>(null)
  const [rows, setRows] = useState<any[] | null>(null)
  const [reveal, setReveal] = useState(false)
  const [jobId, setJobId] = useState<string | null>(null)
  const job = useJob(jobId); const run = useRunner(); const notify = useToast()
  useEffect(() => { if (!voice && voices[0]) setVoice(voices[0].name) }, [voices, voice])
  const go = async () => {
    setRows(null); setReveal(false)
    try { setRows(await run(api.compare(voice, text, other), (j) => setJobId(j.id))) } catch (e: any) { notify('Comparison failed', e.message, 'error') }
  }
  const nonce = useMemo(() => Date.now(), [rows])
  return (
    <Section index="Blind test" title="Which one sounds like you?" desc="Every downloaded voice model — and, optionally, a clip from another tool reading the same text — played without names. Pick the closest, then reveal.">
      <div className="grid gap-5 md:grid-cols-[240px_1fr]">
        <div className="space-y-4">
          <div><label className="label">Voice</label>
            <select className="field" value={voice} onChange={(e) => setVoice(e.target.value)}>{voices.map((x) => <option key={x.name}>{x.name}</option>)}</select></div>
          <div><label className="label">Other tool’s clip (optional)</label><input type="file" accept="audio/*" className="block w-full text-[12px] text-mute file:mr-3 file:rounded-full file:border file:border-rule-2 file:bg-transparent file:px-3 file:py-1.5 file:text-ink" onChange={(e) => setOther(e.target.files?.[0] ?? null)} /></div>
        </div>
        <div><label className="label">Text to speak</label><textarea className="field min-h-[104px] resize-none" maxLength={600} value={text} onChange={(e) => setText(e.target.value)} /></div>
      </div>
      <div className="mt-5 flex items-center gap-3">
        <button className="btn-ink" onClick={go} disabled={!voice || !text.trim() || job?.state === 'running'}>Make clips</button>
        {rows && <button className="btn-line" onClick={() => setReveal(true)}><Eye className="size-4" /> Reveal names</button>}
      </div>
      {job && job.state !== 'done' && <JobRun job={job} className="mt-5" compact />}
      {rows && (
        <div className="mt-6 grid gap-2">
          {rows.map((r) => (
            <AudioPlayer key={r.clip} src={`${r.url}?v=${nonce}`}
              label={<span className="font-mono text-[12px] uppercase tracking-wider">Clip {r.clip}{reveal && <> · <DecryptedText text={String(r.model)} animateOn="view" sequential speed={30} className="text-signal" /></>}</span>}
              meta={reveal ? `MATCH ${r.match.toFixed(2)} · ${(r.word_errors * 100).toFixed(0)}% WER${r.speed ? ` · ${r.speed.toFixed(1)}×` : ''}` : ''} tone={reveal ? 'signal' : 'ink'} />
          ))}
        </div>
      )}
    </Section>
  )
}

export default function Voices() {
  const { voices } = useData()
  const [adding, setAdding] = useState(false)
  const show = adding || voices.length === 0
  return (
    <div className="space-y-8">
      <PageHeader index="02" tag="Voices" title="Your voices" sub="Noise is stripped before cloning, consent is checked live, and sample clips are spoken the moment a voice is saved."
        actions={!show && <button className="btn-ink" onClick={() => setAdding(true)}><Plus className="size-4" /> New voice</button>} />
      {show && <NewVoice onDone={() => setAdding(false)} />}
      {voices.length === 0 && !show && <EmptyState title="No voices yet" text="Record 30–60 seconds to clone your voice." />}
      {voices.map((v, i) => <VoiceCard key={v.name} v={v} index={i} />)}
      {voices.length > 0 && <Compare />}
    </div>
  )
}
