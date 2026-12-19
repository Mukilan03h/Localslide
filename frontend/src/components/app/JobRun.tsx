import { CircleStop } from 'lucide-react'
import ShinyText from '@/components/reactbits/ShinyText'
import { ToolCallCard, ToolCallGroup } from '@/components/ui/tool-call-card'
import { api, type Job } from '@/lib/api'
import { cn } from '@/lib/utils'

/** A job as a live run: a tape-style progress bar, every step as an AffectUI tool-call row, and Stop. */
export function JobRun({ job, className, compact }: { job: Job; className?: string; compact?: boolean }) {
  const active = job.state === 'running' || job.state === 'queued'
  const dur = (job.finished ?? Date.now() / 1000) - (job.started ?? job.created)
  const pct = Math.round((job.state === 'done' ? 1 : job.progress) * 100)
  return (
    <div className={cn('space-y-3', className)}>
      <div className="flex items-center gap-3">
        <span className={cn('lamp', active ? 'animate-lamp bg-signal' : job.state === 'done' ? 'bg-ok' : job.state === 'failed' ? 'bg-bad' : 'bg-mute')} />
        <span className="min-w-0 flex-1 truncate text-[13px]">
          {active ? <ShinyText text={job.state === 'queued' ? `Waiting${job.position ? ` · #${job.position} in line` : ''}` : job.message} speed={2.4} color="#45403a" shineColor="#ff4f1f" />
            : <span className="text-ink-2">{job.state === 'done' ? 'Finished' : job.state === 'failed' ? 'Failed' : 'Stopped'} in {dur.toFixed(0)} s</span>}
        </span>
        <span className="font-mono text-[11px] text-mute tabular-nums">{pct}%</span>
        {active && <button className="btn-text h-7 text-[12px]" onClick={() => api.cancel(job.id)}><CircleStop className="size-3.5" /> Stop</button>}
      </div>
      <div className="relative h-[6px] overflow-hidden rounded-full bg-tape">
        <div className={cn('absolute inset-y-0 left-0 rounded-full transition-[width] duration-700', job.state === 'failed' ? 'bg-bad' : 'bg-ink')} style={{ width: `${pct}%` }} />
        {active && <div className="absolute inset-y-0 w-1.5 rounded-full bg-signal transition-[left] duration-700" style={{ left: `calc(${pct}% - 3px)` }} />}
      </div>
      {!compact && job.steps.length > 0 && (
        <ToolCallGroup label={job.title} runningLabel={job.message} duration={dur * 1000} defaultOpen>
          {job.steps.map((s, i) => (
            <ToolCallCard key={i} name={s.label}
              status={s.state === 'running' ? 'running' : s.state === 'done' ? 'success' : 'error'}
              startedAt={s.started * 1000} duration={s.ended ? (s.ended - s.started) * 1000 : undefined}
              error={s.state === 'failed' && i === job.steps.length - 1 ? job.error ?? undefined : s.state === 'cancelled' ? 'Stopped' : undefined} />
          ))}
        </ToolCallGroup>
      )}
      {job.state === 'failed' && job.error && <p className="whitespace-pre-line rounded-[10px] bg-signal-soft px-3.5 py-2.5 text-[13px] text-bad">{job.error}</p>}
    </div>
  )
}
