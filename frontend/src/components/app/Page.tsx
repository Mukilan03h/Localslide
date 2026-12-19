import SplitText from '@/components/reactbits/SplitText'
import Counter from '@/components/reactbits/Counter'
import { cn } from '@/lib/utils'

export function PageHeader({ index, tag, title, sub, actions, className }: { index?: string; tag?: string; title: string; sub?: React.ReactNode; actions?: React.ReactNode; className?: string }) {
  return (
    <header className={cn('mb-10 grid gap-6 border-b border-rule pb-8 md:grid-cols-[1fr_auto] md:items-end', className)}>
      <div className="min-w-0">
        {(index || tag) && <p className="tag mb-4 flex items-center gap-3">{index && <span className="text-signal">{index}</span>}{tag}</p>}
        <SplitText key={title} text={title} tag="h1" splitType="words" delay={45} duration={0.7} trigger="load" textAlign="left"
          className="headline text-[52px] leading-[0.95] md:text-[64px]" />
        {sub && <p className="mt-4 max-w-[640px] text-[15.5px] leading-relaxed text-ink-2">{sub}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </header>
  )
}

export function Section({ title, desc, children, aside, className, index }: { title: string; desc?: React.ReactNode; children: React.ReactNode; aside?: React.ReactNode; className?: string; index?: string }) {
  return (
    <section className={cn('sheet p-6 md:p-7', className)}>
      <div className="mb-6 flex items-start justify-between gap-6">
        <div>
          {index && <p className="tag mb-2 text-signal">{index}</p>}
          <h2 className="text-[19px] font-[650] tracking-[-0.02em]">{title}</h2>
          {desc && <p className="mt-1.5 max-w-[620px] text-[13.5px] leading-relaxed text-mute">{desc}</p>}
        </div>
        {aside}
      </div>
      {children}
    </section>
  )
}

/** A horizontal VU-style meter. */
export function Meter({ label, value, max = 1, fmt, tone = 'ink' }: { label: string; value: number; max?: number; fmt?: (v: number) => string; tone?: 'ink' | 'ok' | 'warn' | 'signal' }) {
  const c = { ink: '#151311', ok: '#1d7a55', warn: '#b87700', signal: '#ff4f1f' }[tone]
  const n = 30; const on = Math.round(Math.max(0, Math.min(1, value / max)) * n)
  return (
    <div>
      <div className="mb-1.5 flex items-baseline justify-between"><span className="tag">{label}</span><span className="font-mono text-[12px] text-ink tabular-nums">{fmt ? fmt(value) : value}</span></div>
      <div className="flex h-2.5 gap-[2px]">{Array.from({ length: n }).map((_, i) => <span key={i} className="flex-1 rounded-[1px] transition-colors duration-500" style={{ background: i < on ? c : 'rgb(21 19 17 / 0.08)', transitionDelay: `${i * 12}ms` }} />)}</div>
    </div>
  )
}

/** Rolling digits, like a tape counter. */
export function Tape({ seconds, size = 28, className }: { seconds: number; size?: number; className?: string }) {
  const m = Math.floor(seconds / 60); const s = Math.round(seconds % 60)
  return (
    <span className={cn('inline-flex items-baseline font-mono text-ink', className)}>
      <Counter value={m} minDigits={2} fontSize={size} fontWeight={500} textColor="#151311" tabular />
      <span style={{ fontSize: size }} className="px-0.5 leading-none text-mute">:</span>
      <Counter value={s} minDigits={2} fontSize={size} fontWeight={500} textColor="#151311" tabular />
    </span>
  )
}

export function Spinner({ className }: { className?: string }) {
  return <span className={cn('inline-block size-4 animate-spin rounded-full border-2 border-current/20 border-t-current', className)} />
}

export function Lamp({ state }: { state: 'ready' | 'outdated' | 'none' | 'silent' | 'hidden' | 'live' }) {
  const c = { ready: 'bg-ok', outdated: 'bg-warn', none: 'bg-ink/25', silent: 'bg-ink/10 ring-1 ring-ink/20', hidden: 'bg-transparent ring-1 ring-ink/20', live: 'bg-signal animate-lamp' }[state]
  return <span className={cn('lamp', c)} />
}
