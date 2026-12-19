import { Plus, X } from 'lucide-react'
import { useState } from 'react'
import FadeContent from '@/components/reactbits/FadeContent'
import TiltedCard from '@/components/reactbits/TiltedCard'
import { EmptyState } from '@/components/ui/empty-state'
import { PageHeader } from '@/components/app/Page'
import { TopicCard, UploadCard } from '@/components/app/NewProject'
import type { ProjectCard } from '@/lib/api'
import { api } from '@/lib/api'
import { useData } from '@/lib/data'
import { navigate } from '@/lib/router'

export function ago(t: number) {
  const s = Date.now() / 1000 - t
  if (s < 60) return 'just now'
  if (s < 3600) return `${Math.floor(s / 60)} min ago`
  if (s < 86400) return `${Math.floor(s / 3600)} h ago`
  return new Date(t * 1000).toLocaleDateString()
}

function Cover({ p }: { p: ProjectCard }) {
  const [broken, setBroken] = useState(false)
  return (
    <div className="relative aspect-video overflow-hidden rounded-[12px] bg-ink">
      {!broken && <img src={api.url.thumb(p.id, 1)} alt="" className="size-full object-cover" onError={() => setBroken(true)} />}
      {broken && (
        <div className="flex size-full flex-col justify-between p-4 text-paper">
          <span className="h-1 w-10 rounded-full bg-signal" />
          <span className="line-clamp-2 text-[17px] font-[680] leading-tight tracking-tight">{p.name}</span>
        </div>
      )}
    </div>
  )
}

export function ProjectGrid({ items }: { items: ProjectCard[] }) {
  return (
    <div className="grid gap-x-6 gap-y-10 sm:grid-cols-2 xl:grid-cols-3">
      {items.map((p, i) => {
        const pct = p.narrated / Math.max(1, p.slides)
        return (
          <FadeContent key={p.id} duration={0.6} delay={i * 0.05}>
            <button className="group block w-full text-left" onClick={() => navigate(`/studio/${encodeURIComponent(p.id)}`)}>
              <TiltedCard containerHeight="auto" containerWidth="100%" imageWidth="100%" imageHeight="auto" shadow={0} rotateAmplitude={7} scaleOnHover={1.03} showTooltip={false} radius={14} glare={0.15}>
                <div className="rounded-[14px] border border-rule bg-sheet p-2 shadow-[0_1px_0_rgb(21_19_17/0.04),0_18px_40px_-28px_rgb(21_19_17/0.5)]">
                  <Cover p={p} />
                </div>
              </TiltedCard>
              <div className="mt-4 flex items-start justify-between gap-4 px-1">
                <div className="min-w-0">
                  <p className="truncate text-[16px] font-[640] tracking-tight group-hover:underline group-hover:decoration-signal group-hover:decoration-2 group-hover:underline-offset-4">{p.name}</p>
                  <p className="mt-0.5 font-mono text-[11px] uppercase tracking-wider text-mute">{p.source === 'topic' ? 'From topic' : 'Uploaded'} · {ago(p.updated)}</p>
                </div>
                <div className="shrink-0 text-right">
                  <p className="font-mono text-[13px] tabular-nums">{p.narrated}<span className="text-mute">/{p.slides}</span></p>
                  <div className="mt-1.5 flex gap-[2px]">
                    {Array.from({ length: Math.min(p.slides, 16) }).map((_, k) => (
                      <span key={k} className="h-2.5 w-[5px] rounded-[1px]" style={{ background: k / Math.min(p.slides, 16) < pct ? '#1d7a55' : 'rgb(21 19 17 / 0.12)' }} />
                    ))}
                  </div>
                </div>
              </div>
            </button>
          </FadeContent>
        )
      })}
    </div>
  )
}

export default function Studio() {
  const { projects } = useData()
  const [adding, setAdding] = useState(false)
  return (
    <div>
      <PageHeader index="01" tag="Studio" title="Presentations" sub="Each deck keeps its scripts and finished takes, so you can stop at any point and come back."
        actions={<button className={adding ? 'btn-line' : 'btn-ink'} onClick={() => setAdding((a) => !a)}>{adding ? <><X className="size-4" /> Close</> : <><Plus className="size-4" /> New presentation</>}</button>} />
      {(adding || projects.length === 0) && (
        <div className="mb-14 grid gap-6 lg:grid-cols-2"><TopicCard /><UploadCard /></div>
      )}
      {projects.length ? <ProjectGrid items={projects} /> : <EmptyState title="No presentations yet" text="Start from a topic or narrate a .pptx you already have." />}
    </div>
  )
}
