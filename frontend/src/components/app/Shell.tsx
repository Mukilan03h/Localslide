import { Globe, Lock, X } from 'lucide-react'
import { useEffect, useState } from 'react'
import AnimatedList from '@/components/reactbits/AnimatedList'
import CurvedLoop from '@/components/reactbits/CurvedLoop'
import Noise from '@/components/reactbits/Noise'
import PillNav from '@/components/reactbits/PillNav'
import { useData } from '@/lib/data'
import { useJobs } from '@/lib/jobs'
import { navigate, usePath } from '@/lib/router'
import { cn, DEVICE } from '@/lib/utils'
import { JobRun } from './JobRun'

const NAV = [
  { href: '/', label: 'Home' },
  { href: '/studio', label: 'Studio' },
  { href: '/voices', label: 'Voices' },
  { href: '/models', label: 'Models' },
  { href: '/settings', label: 'Settings' },
]

export function Logo() {
  return (
    <span className="flex items-center gap-2 pr-1">
      <span className="relative grid size-7 place-items-center rounded-full bg-ink">
        <span className="size-2.5 rounded-full bg-signal" />
      </span>
      <span className="text-[16px] font-[720] tracking-[-0.04em] text-ink">localslide</span>
    </span>
  )
}

export function Shell({ children }: { children: React.ReactNode }) {
  const path = usePath()
  const { jobs, connected } = useJobs()
  const { status, offline } = useData()
  const [open, setOpen] = useState(false)
  const active = jobs.filter((j) => j.state === 'running' || j.state === 'queued')
  const visible = jobs.filter((j) => j.kind !== 'thumbs').slice(0, 12)
  const current = NAV.slice().reverse().find((n) => (n.href === '/' ? path === '/' : path.startsWith(n.href)))?.href ?? '/'

  useEffect(() => { const k = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false); addEventListener('keydown', k); return () => removeEventListener('keydown', k) }, [])
  useEffect(() => { scrollTo({ top: 0 }) }, [path])

  const w = status?.writer
  return (
    <div className="relative flex min-h-full flex-col">
      <Noise opacity={0.05} size={1.6} fps={12} blendMode="multiply" fixed zIndex={60} />

      <header className="sticky top-0 z-40 border-b border-rule bg-paper/85 backdrop-blur-md">
        <div className="mx-auto flex h-16 w-full max-w-[1280px] items-center gap-4 px-5 md:px-10">
          <button onClick={() => navigate('/')} aria-label="LocalSlide home"><Logo /></button>
          <div className="mx-auto hidden md:block">
            <PillNav items={NAV} activeHref={current} theme="light" size="sm" surface="solid" indicator="pill" hoverEffect="glide"
              highlightColor="#151311" highlightTextColor="#f2eee5" layout="joined"
              onItemClick={(item, _i, e) => { e.preventDefault(); if (item.href) navigate(item.href) }} />
          </div>
          <div className="ml-auto flex items-center gap-2 md:ml-0">
            <span className="hidden items-center gap-1.5 rounded-full border border-rule px-3 py-1.5 text-[11.5px] lg:flex"
              title={w?.sends_data ? `Slide text goes to ${w.host} to write scripts. Voices never leave this ${DEVICE}.` : `Everything runs on this ${DEVICE}.`}>
              {w?.sends_data ? <Globe className="size-3.5 text-warn" /> : <Lock className="size-3.5 text-ok" />}
              <span className="font-mono uppercase tracking-wider text-ink-2">{w?.sends_data ? 'Writer online' : 'Fully local'}</span>
            </span>
            <button onClick={() => setOpen(true)}
              className={cn('flex h-9 items-center gap-2 rounded-full px-3.5 font-mono text-[11.5px] uppercase tracking-wider transition',
                active.length ? 'bg-signal text-white' : 'border border-rule text-ink-2 hover:border-rule-2')}>
              <span className={cn('lamp', active.length ? 'animate-lamp bg-white' : 'bg-ink/25')} />
              {active.length ? `On air · ${active.length}` : 'Idle'}
            </button>
          </div>
        </div>
        {(offline || !connected) && <p className="bg-bad py-1 text-center font-mono text-[11px] uppercase tracking-wider text-white">Lost connection to the LocalSlide server — reconnecting</p>}
      </header>

      <main className="relative mx-auto w-full max-w-[1280px] flex-1 px-5 py-12 md:px-10">{children}</main>

      <nav aria-label="Sections" className="fixed inset-x-0 bottom-0 z-40 border-t border-rule bg-paper/92 pb-[env(safe-area-inset-bottom)] backdrop-blur-md md:hidden">
        <div className="grid grid-cols-5">
          {NAV.map((n) => (
            <button key={n.href} onClick={() => navigate(n.href)} aria-current={current === n.href ? 'page' : undefined}
              className={cn('relative flex h-14 flex-col items-center justify-center gap-1 text-[12px] font-[560] tracking-[-0.01em] transition',
                current === n.href ? 'text-ink' : 'text-mute')}>
              <span className={cn('h-[3px] w-6 rounded-full transition', current === n.href ? 'bg-signal' : 'bg-transparent')} />
              {n.label}
            </button>
          ))}
        </div>
      </nav>

      <footer className="mt-16 overflow-hidden border-t border-rule pb-16 md:pb-0">
        <CurvedLoop marqueeText={`Your slides ✦ Your voice ✦ Your ${DEVICE} ✦ `} speed={0.6} curveAmount={0} interactive={false} color="rgb(21 19 17 / 0.08)" fontWeight={760} />
        <div className="mx-auto flex max-w-[1280px] flex-wrap items-center justify-between gap-3 px-5 pb-8 font-mono text-[11px] uppercase tracking-wider text-mute md:px-10">
          <span>LocalSlide · runs on 127.0.0.1 · voices never leave this {DEVICE}</span>
          <span>{w?.label ?? ''}</span>
        </div>
      </footer>

      {open && (
        <div className="fixed inset-0 z-50 flex justify-end bg-ink/25 backdrop-blur-[2px]" onClick={() => setOpen(false)}>
          <div className="animate-rise h-full w-[480px] max-w-full overflow-y-auto border-l border-rule bg-sheet p-7" onClick={(e) => e.stopPropagation()} role="dialog" aria-label="Activity">
            <div className="mb-7 flex items-start justify-between">
              <div>
                <p className="tag mb-2">Control room</p>
                <h2 className="headline text-[40px] leading-none">Activity</h2>
                <p className="mt-2 text-[13px] text-mute">Heavy work runs one task at a time so it fits in memory.</p>
              </div>
              <button className="btn-line btn-sq" onClick={() => setOpen(false)} aria-label="Close"><X className="size-4" /></button>
            </div>
            {active.length > 0 && (
              <div className="mb-8 space-y-6">
                {active.map((j) => <div key={j.id} className="space-y-2"><p className="text-[14px] font-[600]">{j.title}</p><JobRun job={j} /></div>)}
              </div>
            )}
            <p className="tag mb-3">Log</p>
            {visible.length === 0 ? <p className="text-sm text-mute">Nothing has run yet.</p> : (
              <AnimatedList theme="light" accentColor="#ff4f1f" showGradients={false} enableArrowNavigation={false} displayScrollbar={false} maxHeight="none"
                items={visible.filter((j) => !active.includes(j)).map((j) => ({
                  id: j.id,
                  icon: <span className={cn('lamp', j.state === 'done' ? 'bg-ok' : j.state === 'failed' ? 'bg-bad' : 'bg-mute')} />,
                  title: j.title,
                  description: j.state === 'failed' ? j.error ?? 'Failed' : j.message,
                  meta: <span className="font-mono">{j.finished && j.started ? `${(j.finished - j.started).toFixed(0)} s` : j.state}</span>,
                }))} />
            )}
          </div>
        </div>
      )}
    </div>
  )
}
