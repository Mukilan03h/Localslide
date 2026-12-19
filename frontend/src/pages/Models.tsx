import { Check, Download, Trash2 } from 'lucide-react'
import { useState } from 'react'
import FadeContent from '@/components/reactbits/FadeContent'
import ShinyText from '@/components/reactbits/ShinyText'
import { AlertDialog } from '@/components/ui/dialog'
import { JobRun } from '@/components/app/JobRun'
import { PageHeader } from '@/components/app/Page'
import { api, type Model } from '@/lib/api'
import { useData } from '@/lib/data'
import { useJob, useRunner } from '@/lib/jobs'
import { useToast } from '@/lib/toast'
import { cn, DEVICE, PHONE } from '@/lib/utils'

const SIZE: Record<string, string> = PHONE
  ? { turbo: '0.86 GB', turbo_hq: '1.25 GB', gemma: '3.1 GB', qwen: '1.3 GB', checker: '0.1 GB', listener: '0.16 GB', cleaner: '11 MB' }
  : { turbo: '3.0 GB', nano: '1.9 GB', gemma: '3.1 GB', qwen: '1.3 GB', checker: '0.1 GB', listener: '0.15 GB', cleaner: '11 MB' }
const ABOUT: Record<string, string> = {
  turbo: PHONE ? 'Chatterbox Turbo compressed for phones. Measured 0.74 likeness and 7% word errors on a test voice.' : 'Best voice match on a laptop CPU. Measured 0.80 likeness and 5% word errors.',
  turbo_hq: 'Same model with a full-precision decoder: a little closer to your voice, 0.4 GB more to download.',
  nano: 'For slow or low-memory computers. About twice as fast, slightly less close.',
  gemma: `Writes slides and scripts on this ${DEVICE}. Phone-class model; the most accurate in our tests.`,
  qwen: 'Lighter writer. Quicker to download, but made more factual slips in testing.',
  checker: 'Scores every clip against your voice so a bad take is redone.',
  listener: 'Transcribes spoken topics, checks consent, and catches skipped words.',
  cleaner: 'Removes background noise from voice samples at full 48 kHz.',
}

function Row({ m, i }: { m: Model; i: number }) {
  const [jobId, setJobId] = useState<string | null>(null)
  const job = useJob(jobId); const run = useRunner(); const notify = useToast(); const { refresh } = useData()
  const busy = job?.state === 'running' || job?.state === 'queued'
  const get = async () => {
    try { await run(api.downloadModel(m.key), (j) => setJobId(j.id)); notify('Downloaded', m.label, 'ok'); refresh() }
    catch (e: any) { notify('Download failed', e.message, 'error') }
  }
  return (
    <li className="group grid gap-4 border-t border-rule py-6 md:grid-cols-[56px_1fr_120px_200px] md:items-center">
      <span className="font-mono text-[12px] text-mute">{String(i + 1).padStart(2, '0')}</span>
      <div className="min-w-0">
        <p className="flex items-center gap-2.5 text-[18px] font-[640] tracking-tight">
          <span className={cn('lamp', m.installed ? 'bg-ok' : busy ? 'animate-lamp bg-signal' : 'bg-ink/20')} />{m.label}
        </p>
        <p className="mt-1 max-w-[560px] text-[13.5px] text-mute">{ABOUT[m.key]}</p>
        {job && job.state !== 'done' && <JobRun job={job} compact className="mt-3 max-w-[560px]" />}
      </div>
      <div className="font-mono text-[11.5px] uppercase tracking-wider text-mute"><p className="text-ink">{SIZE[m.key] ?? ''}</p><p>{m.licence}</p></div>
      <div className="flex md:justify-end">
        {m.installed ? (
          m.kind === 'required' ? <span className="inline-flex items-center gap-1.5 font-mono text-[11.5px] uppercase tracking-wider text-ok"><Check className="size-3.5" /> Installed</span> : (
            <AlertDialog trigger={<button className="btn-text h-8 text-[12.5px] hover:text-bad"><Trash2 className="size-3.5" /> Remove</button>}
              title={`Remove ${m.label}?`} description="It can be downloaded again later." confirmLabel="Remove" danger
              onConfirm={async () => { await api.removeModel(m.key); refresh() }} />
          )
        ) : (
          <button className="btn-ink" onClick={get} disabled={busy}>
            {busy ? <ShinyText text="Downloading" color="#f2eee5" shineColor="#ff4f1f" speed={2} /> : <><Download className="size-4" /> Download</>}
          </button>
        )}
      </div>
    </li>
  )
}

export default function Models() {
  const { status } = useData()
  const groups: [string, string, Model['kind']][] = [
    ['Voice', 'Turns scripts into speech in your voice.', 'voice'],
    ['Writer', 'Optional. You can use NVIDIA NIM or any OpenAI-compatible endpoint instead (Settings).', 'writer'],
    ['Helpers', 'Small, and added automatically with your first download.', 'required'],
  ]
  const installed = status?.models.filter((m) => m.installed).length ?? 0
  return (
    <div>
      <PageHeader index="03" tag="Models" title="The rack" sub="Every model is pinned to one exact version, so your voice sounds the same next month. Interrupted downloads resume."
        actions={status && (
          <dl className="flex gap-8 font-mono">
            <div><dt className="tag">Cores</dt><dd className="text-[26px]">{status.cpu}</dd></div>
            {status.ram_gb && <div><dt className="tag">Memory</dt><dd className={cn('text-[26px]', status.ram_gb < 8 && 'text-warn')}>{status.ram_gb.toFixed(0)}<span className="text-[13px] text-mute"> GB</span></dd></div>}
            <div><dt className="tag">Installed</dt><dd className="text-[26px]">{installed}<span className="text-[13px] text-mute">/{status.models.length}</span></dd></div>
          </dl>
        )} />
      {status?.ram_gb && status.ram_gb < 8 && <p className="mb-10 rounded-[12px] bg-warn-soft px-4 py-3 text-[13.5px] text-warn">{PHONE ? 'This phone has under 8 GB of memory. Use Qwen or a cloud writer in Settings if slide writing fails.' : 'This computer has under 8 GB of memory. Choose Nano and Qwen, or a cloud writer in Settings.'}</p>}
      <div className="space-y-16">
        {groups.map(([t, d, k]) => (
          <FadeContent key={k} duration={0.6}>
            <section className="grid gap-6 lg:grid-cols-[240px_1fr]">
              <div><h2 className="headline text-[34px] leading-none">{t}</h2><p className="mt-3 text-[13.5px] text-mute">{d}</p></div>
              <ul className="border-b border-rule">{status?.models.filter((m) => m.kind === k).map((m, i) => <Row key={m.key} m={m} i={i} />)}</ul>
            </section>
          </FadeContent>
        ))}
      </div>
    </div>
  )
}
