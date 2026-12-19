import { Mic, RotateCcw, Square, Upload } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import CircularText from '@/components/reactbits/CircularText'
import ElectricBorder from '@/components/reactbits/ElectricBorder'
import { cn } from '@/lib/utils'
import { fmtTime } from './AudioPlayer'

export type Take = { blob: Blob; name: string; seconds: number; url: string }

type Props = {
  onTake: (t: Take | null) => void
  take?: Take | null
  minSeconds?: number
  idealSeconds?: [number, number]
  allowUpload?: boolean
  accept?: string
  hint?: React.ReactNode
  compact?: boolean
}

const SEGMENTS = 28

/** Record from the microphone with a VU meter and an ON AIR ring, or upload a file. */
export function Recorder({ onTake, take, minSeconds = 0, idealSeconds, allowUpload = true, accept = 'audio/*', hint, compact }: Props) {
  const [rec, setRec] = useState(false)
  const [secs, setSecs] = useState(0)
  const [level, setLevel] = useState(0)
  const [peak, setPeak] = useState(0)
  const [err, setErr] = useState('')
  const stopRef = useRef<() => void>(() => {})
  const file = useRef<HTMLInputElement>(null)
  useEffect(() => () => stopRef.current(), [])

  const start = async () => {
    setErr('')
    if (!navigator.mediaDevices?.getUserMedia) { setErr('This browser cannot record. Upload a recording instead.'); return }
    let stream: MediaStream
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false, channelCount: 1 } })
    } catch (e: any) {
      setErr(e?.name === 'NotAllowedError'
        ? 'Microphone access is blocked. Allow it from the icon in the address bar, or upload a recording instead.'
        : 'No microphone was found. Plug one in, or upload a recording instead.')
      return
    }
    const ctx = new AudioContext(); const an = ctx.createAnalyser(); an.fftSize = 1024; ctx.createMediaStreamSource(stream).connect(an)
    const data = new Float32Array(an.fftSize); let raf = 0; let top = 0
    const tick = () => {
      an.getFloatTimeDomainData(data); let s = 0; let p = 0
      for (const v of data) { s += v * v; p = Math.max(p, Math.abs(v)) }
      setLevel(Math.min(1, Math.sqrt(s / data.length) * 5)); top = Math.max(top * 0.994, p); setPeak(top)
      raf = requestAnimationFrame(tick)
    }
    tick()
    const mime = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg'].find((m) => MediaRecorder.isTypeSupported(m)) || ''
    const mr = new MediaRecorder(stream, mime ? { mimeType: mime, audioBitsPerSecond: 256000 } : undefined)
    const chunks: Blob[] = []; const t0 = Date.now()
    const timer = setInterval(() => setSecs((Date.now() - t0) / 1000), 100)
    mr.ondataavailable = (e) => e.data.size && chunks.push(e.data)
    mr.onstop = () => {
      const blob = new Blob(chunks, { type: mr.mimeType || 'audio/webm' })
      const ext = blob.type.includes('mp4') ? 'm4a' : blob.type.includes('ogg') ? 'ogg' : 'webm'
      onTake({ blob, name: `recording.${ext}`, seconds: (Date.now() - t0) / 1000, url: URL.createObjectURL(blob) })
    }
    stopRef.current = () => {
      clearInterval(timer); cancelAnimationFrame(raf)
      if (mr.state !== 'inactive') mr.stop()
      stream.getTracks().forEach((t) => t.stop()); ctx.close().catch(() => {}); setRec(false); setLevel(0)
    }
    mr.start(250); setRec(true); setSecs(0)
  }

  const onFile = (f?: File | null) => {
    if (!f) return
    const url = URL.createObjectURL(f); const a = new Audio(url)
    a.onloadedmetadata = () => onTake({ blob: f, name: f.name, seconds: isFinite(a.duration) ? a.duration : 0, url })
    a.onerror = () => setErr('This file could not be read. Use WAV, MP3, M4A, OGG or WebM.')
  }

  const ideal = idealSeconds && secs >= idealSeconds[0] && secs <= idealSeconds[1]
  const size = compact ? 64 : 104

  const body = (
    <div className={cn('flex flex-wrap items-center gap-x-5 gap-y-3 rounded-[14px] border bg-sheet', compact ? 'p-3' : 'p-5', rec ? 'border-transparent' : 'border-rule')}>
      <div className="relative grid shrink-0 place-items-center" style={{ width: size, height: size }}>
        {rec && (
          <div className="absolute inset-0">
            <CircularText text="ON AIR • RECORDING • ON AIR • RECORDING • " spinDuration={14} size={size} fontSize={compact ? 6.5 : 8.5} fontWeight={600} letterSpacing={2} color="#ff4f1f" />
          </div>
        )}
        <button onClick={rec ? () => stopRef.current() : start} aria-label={rec ? 'Stop recording' : 'Start recording'}
          className={cn('relative grid place-items-center rounded-full transition hover:scale-[1.05]', rec ? 'bg-signal text-white' : 'bg-ink text-paper')}
          style={{ width: size * 0.56, height: size * 0.56 }}>
          {rec ? <Square className="size-5" fill="currentColor" /> : <Mic className={compact ? 'size-4' : 'size-6'} />}
        </button>
      </div>

      <div className="min-w-[150px] flex-1">
        {rec ? (
          <>
            <div className="flex items-baseline justify-between gap-3">
              <span className="flex items-center gap-2 text-[14px] font-[560]"><span className="lamp animate-lamp bg-signal" /> Recording</span>
              <span className={cn('font-mono text-[15px] tabular-nums', ideal ? 'text-ok' : 'text-ink')}>{fmtTime(secs)}
                {idealSeconds && <span className="text-[11px] text-mute"> / aim {idealSeconds[0]}–{idealSeconds[1]} s</span>}</span>
            </div>
            <div className="mt-2.5 flex h-3 gap-[3px]" aria-label="Input level">
              {Array.from({ length: SEGMENTS }).map((_, i) => (
                <span key={i} className="flex-1 rounded-[2px] transition-colors duration-75"
                  style={{ background: i / SEGMENTS < level ? (i > SEGMENTS - 4 ? '#c8341c' : i > SEGMENTS - 9 ? '#e3a21a' : '#1d7a55') : 'rgb(21 19 17 / 0.08)' }} />
              ))}
            </div>
            <p className="mt-2 text-[12.5px] text-mute">
              {peak > 0.98 ? <span className="text-bad">Too loud — lean back a little.</span> : level < 0.06 && secs > 2 ? <span className="text-warn">Very quiet — move closer.</span> : 'Good level: mostly green, never red.'}
            </p>
          </>
        ) : take ? (
          <div className="flex items-center justify-between gap-3">
            <div className="min-w-0">
              <p className="truncate text-[14px] font-[560]">{take.name}</p>
              <p className={cn('font-mono text-[11.5px]', take.seconds && take.seconds < minSeconds ? 'text-warn' : 'text-mute')}>
                {take.seconds ? `${take.seconds.toFixed(1)} s` : ''}{take.seconds && take.seconds < minSeconds ? ` · at least ${minSeconds} s needed` : ' · ready'}
              </p>
            </div>
            <button className="btn-text" onClick={() => onTake(null)}><RotateCcw className="size-3.5" /> Redo</button>
          </div>
        ) : (
          <div>
            <p className="text-[14.5px] font-[560]">Press to start recording</p>
            <p className="mt-0.5 text-[12.5px] text-mute">{hint ?? 'Your browser asks for the microphone the first time.'}</p>
          </div>
        )}
      </div>
      {allowUpload && !rec && !take && (
        <>
          <input ref={file} type="file" accept={accept} hidden onChange={(e) => onFile(e.target.files?.[0])} />
          <button className="btn-line" onClick={() => file.current?.click()}><Upload className="size-3.5" /> Upload</button>
        </>
      )}
    </div>
  )

  return (
    <div>
      {rec ? <ElectricBorder color="#ff4f1f" speed={0.8} chaos={0.4} thickness={1.5} borderRadius={14} theme="light">{body}</ElectricBorder> : body}
      {err && <p className="mt-2.5 rounded-[10px] bg-warn-soft px-3 py-2 text-[13px] text-warn">{err}</p>}
    </div>
  )
}
