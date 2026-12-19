import { Pause, Play } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { cn } from '@/lib/utils'

// Only one clip plays at a time across the app.
let current: HTMLAudioElement | null = null

const peaksCache = new Map<string, number[]>()
async function peaks(src: string, bars: number) {
  const k = `${src}|${bars}`
  if (peaksCache.has(k)) return peaksCache.get(k)!
  const buf = await (await fetch(src)).arrayBuffer()
  const audio = await new OfflineAudioContext(1, 1, 44100).decodeAudioData(buf)
  const d = audio.getChannelData(0); const step = Math.max(1, Math.floor(d.length / bars)); const out: number[] = []
  for (let i = 0; i < bars; i++) {
    let s = 0; let n = 0
    for (let j = i * step; j < Math.min(d.length, (i + 1) * step); j += 4) { s += d[j] * d[j]; n++ }
    out.push(Math.sqrt(s / Math.max(1, n)))
  }
  const max = Math.max(...out, 1e-4)
  const res = out.map((v) => Math.max(0.1, Math.pow(v / max, 0.7)))
  peaksCache.set(k, res); return res
}

export const fmtTime = (s: number) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`

type Props = {
  src: string
  label?: React.ReactNode
  meta?: React.ReactNode
  tone?: 'signal' | 'ink' | 'ok' | 'warn' | 'mute'
  bars?: number
  className?: string
  bare?: boolean
}
const TONE = { signal: '#ff4f1f', ink: '#151311', ok: '#1d7a55', warn: '#b87700', mute: '#8a847a' }

/** A tape-style player: the waveform is the seek bar. */
export function AudioPlayer({ src, label, meta, tone = 'signal', bars = 72, className, bare }: Props) {
  const audio = useRef<HTMLAudioElement>(null)
  const [wave, setWave] = useState<number[] | null>(null)
  const [playing, setPlaying] = useState(false)
  const [t, setT] = useState(0)
  const [dur, setDur] = useState(0)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    let live = true; setWave(null); setFailed(false); setT(0)
    peaks(src, bars).then((p) => live && setWave(p)).catch(() => live && setFailed(true))
    return () => { live = false }
  }, [src, bars])

  const toggle = () => {
    const a = audio.current; if (!a) return
    if (a.paused) { if (current && current !== a) current.pause(); current = a; a.play().catch(() => setFailed(true)) } else a.pause()
  }
  const seek = (e: React.MouseEvent<HTMLDivElement>) => {
    const a = audio.current; if (!a || !dur) return
    const r = e.currentTarget.getBoundingClientRect(); a.currentTime = ((e.clientX - r.left) / r.width) * dur
    if (a.paused) toggle()
  }
  const frac = dur ? t / dur : 0
  const c = TONE[tone]

  return (
    <div className={cn('flex items-center gap-3', !bare && 'rounded-[12px] border border-rule bg-sheet px-3 py-2.5', className)}>
      <audio ref={audio} src={src} preload="metadata"
        onPlay={() => setPlaying(true)} onPause={() => setPlaying(false)} onEnded={() => { setPlaying(false); setT(0) }}
        onTimeUpdate={(e) => setT(e.currentTarget.currentTime)} onLoadedMetadata={(e) => setDur(e.currentTarget.duration)} onError={() => setFailed(true)} />
      <button onClick={toggle} disabled={failed} aria-label={playing ? 'Pause' : 'Play'}
        className="grid size-9 shrink-0 place-items-center rounded-full text-paper transition hover:scale-[1.06] disabled:opacity-30"
        style={{ background: playing ? c : '#151311' }}>
        {playing ? <Pause className="size-3.5" fill="currentColor" /> : <Play className="size-3.5 translate-x-px" fill="currentColor" />}
      </button>
      <div className="min-w-0 flex-1">
        {(label || meta) && (
          <div className="mb-1 flex items-baseline justify-between gap-3">
            <span className="truncate text-[13px] text-ink-2">{label}</span>
            <span className="shrink-0 font-mono text-[10.5px] tracking-wide text-mute">{meta}</span>
          </div>
        )}
        <div className="flex h-7 cursor-pointer items-center gap-[2px]" onClick={seek} role="slider" aria-label="Seek" aria-valuenow={Math.round(frac * 100)}>
          {failed ? <span className="font-mono text-[11px] text-mute">AUDIO UNAVAILABLE</span>
            : (wave ?? Array.from({ length: bars }, () => 0.15)).map((v, i) => (
              <span key={i} className={cn('w-full rounded-[1px] transition-colors duration-150', !wave && 'animate-lamp')}
                style={{ height: `${v * 100}%`, background: i / bars < frac ? c : 'rgb(21 19 17 / 0.22)' }} />
            ))}
        </div>
      </div>
      <span className="w-10 shrink-0 text-right font-mono text-[11px] text-mute tabular-nums">{fmtTime(playing || t ? t : dur)}</span>
    </div>
  )
}
