import { ArrowRight, Check } from 'lucide-react'
import { useRef } from 'react'
import FadeContent from '@/components/reactbits/FadeContent'
import LogoLoop from '@/components/reactbits/LogoLoop'
import RotatingText from '@/components/reactbits/RotatingText'
import ScrollReveal from '@/components/reactbits/ScrollReveal'
import TextType from '@/components/reactbits/TextType'
import VariableProximity from '@/components/reactbits/VariableProximity'
import Waves from '@/components/reactbits/Waves'
import Counter from '@/components/reactbits/Counter'
import { TopicCard, UploadCard } from '@/components/app/NewProject'
import { ProjectGrid } from '@/pages/Studio'
import { useData } from '@/lib/data'
import { Link, navigate } from '@/lib/router'
import { cn, DEVICE } from '@/lib/utils'

const SCRIPT = [
  'Slide 1 — Today we look at how a vaccine teaches your body to recognise a threat before it ever meets the real thing.',
  'Slide 2 — Think of it as a wanted poster: the immune system studies the picture, and remembers the face.',
  'Slide 3 — So what happens on the day the real virus shows up? Let us follow one cell through the first hour.',
]

const WORKS = ['PowerPoint', 'Keynote → .pptx', 'Google Slides → .pptx', 'Gemma 4 · on device', 'NVIDIA NIM', 'OpenAI-compatible', 'Ollama', 'LM Studio', 'vLLM', 'OpenRouter', 'Groq', 'MP4 export']

export default function Home() {
  const { status, voices, projects } = useData()
  const hero = useRef<HTMLDivElement>(null)
  const hasVoiceModel = !!status?.models.some((m) => m.kind === 'voice' && m.installed)
  const writer = !!status && (status.writer.provider !== 'local' || status.models.some((m) => m.kind === 'writer' && m.installed))
  const steps = [
    { label: 'Download the voice model', sub: '≈ 3 GB, once', done: hasVoiceModel, to: '/models' },
    { label: 'Pick a writer', sub: 'Gemma on device, NVIDIA NIM or any OpenAI-compatible endpoint', done: writer, to: '/settings' },
    { label: 'Record your voice', sub: 'Background noise is removed for you', done: voices.length > 0, to: '/voices' },
  ]
  const ready = steps.every((s) => s.done)
  const narrated = projects.reduce((a, p) => a + p.narrated, 0)

  return (
    <div className="space-y-20">
      {/* HERO ---------------------------------------------------------- */}
      <section ref={hero} className="relative -mx-5 -mt-12 overflow-hidden border-b border-rule px-5 pt-16 pb-14 md:-mx-10 md:px-10">
        <div className="pointer-events-none absolute inset-0 opacity-70 [mask-image:linear-gradient(to_bottom,black_30%,transparent)]">
          <Waves lightMode lineColor="rgb(21 19 17 / 0.16)" accentColor="#ff4f1f" backgroundColor="transparent" spacing={14} amplitude={26} speed={0.4} mouseInteraction mouseStrength={0.6} />
        </div>
        <div className="relative grid gap-12 lg:grid-cols-[1.25fr_1fr] lg:items-end">
          <div>
            <p className="tag mb-8 flex items-center gap-3"><span className="lamp animate-lamp bg-signal" /> Rec · runs on this {DEVICE} · no GPU</p>
            <h1 className="headline text-[60px] leading-[0.94] sm:text-[88px] xl:text-[104px]">
              <VariableProximity label="Every slide," containerRef={hero} radius={180} falloff="gaussian"
                fromFontVariationSettings="'wght' 560" toFontVariationSettings="'wght' 800" className="block" />
              <span className="block text-mute">read aloud</span>
              <span className="flex flex-wrap items-baseline gap-x-4">
                <span className="text-mute">for your</span>
                <RotatingText texts={['lecture', 'lesson', 'seminar', 'pitch', 'briefing']} rotationInterval={2400} staggerDuration={0.025} splitBy="characters"
                  highlight highlightColor="#ff4f1f" animatePresenceMode="wait" mainClassName="overflow-hidden rounded-[16px] px-4 pb-[0.08em]" />
              </span>
            </h1>
            <p className="mt-8 max-w-[520px] text-[17px] leading-relaxed text-ink-2">
              Give LocalSlide a topic or a PowerPoint. It writes a script for each slide, speaks it in <em className="not-italic underline decoration-signal decoration-2 underline-offset-4">your own cloned voice</em>, and hands back a deck that plays itself.
            </p>
            <div className="mt-8 flex flex-wrap items-center gap-3">
              <a href="#new" className="btn-ink btn-lg">Start a presentation <ArrowRight className="size-4" /></a>
              <Link to="/voices" className="btn-line btn-lg">Record my voice</Link>
            </div>
          </div>

          {/* the console ---------------------------------------------- */}
          <div className="sheet overflow-hidden">
            <div className="flex items-center justify-between border-b border-rule px-5 py-3">
              <span className="tag">Script · take 01</span>
              <span className="flex items-center gap-1.5 font-mono text-[11px] text-signal"><span className="lamp animate-lamp bg-signal" />REC</span>
            </div>
            <div className="min-h-[168px] px-5 py-5 font-mono text-[14px] leading-[1.7] text-ink">
              <TextType text={SCRIPT} typingSpeed={26} deletingSpeed={8} pauseDuration={2400} cursorCharacter="▍" cursorColor="#ff4f1f" />
            </div>
            <div className="flex h-12 items-end gap-[3px] border-t border-rule px-5 pb-3">
              {Array.from({ length: 56 }).map((_, i) => (
                <span key={i} className="flex-1 rounded-[1px] bg-ink/80 animate-[bar_1.1s_ease-in-out_infinite_alternate]"
                  style={{ height: `${20 + Math.abs(Math.sin(i * 1.7) * 70)}%`, animationDelay: `${(i % 9) * -0.13}s` }} />
              ))}
            </div>
            <div className="grid grid-cols-3 divide-x divide-rule border-t border-rule">
              {([['Voices', voices.length], ['Decks', projects.length], ['Slides voiced', narrated]] as const).map(([k, v]) => (
                <div key={k} className="px-5 py-4">
                  <Counter value={v} minDigits={3} fontSize={24} fontWeight={500} textColor="#151311" tabular />
                  <p className="tag mt-1">{k}</p>
                </div>
              ))}
            </div>
          </div>
        </div>
      </section>

      {/* WORKS WITH --------------------------------------------------- */}
      <div className="-mt-10">
        <LogoLoop speed={40} gap={44} logoHeight={22} fadeOut fadeOutColor="#f2eee5" pauseOnHover scaleOnHover
          logos={WORKS.map((w) => ({ node: <span className="font-mono text-[13px] uppercase tracking-[0.12em] whitespace-nowrap text-ink-2">✦ {w}</span>, title: w }))} />
      </div>

      {/* SETUP -------------------------------------------------------- */}
      {!ready && status && (
        <FadeContent blur duration={0.8}>
          <section className="grid gap-6 lg:grid-cols-[280px_1fr]">
            <div>
              <p className="tag mb-3 text-signal">00 — Before you start</p>
              <h2 className="headline text-[34px] leading-none">Three things, once.</h2>
              <p className="mt-3 text-[14px] text-mute">Everything is free and stays on this {DEVICE}.</p>
            </div>
            <ol className="grid gap-px overflow-hidden rounded-[18px] border border-rule bg-rule md:grid-cols-3">
              {steps.map((s, i) => (
                <li key={s.label}>
                  <button onClick={() => navigate(s.to)} className={cn('group flex h-full w-full flex-col items-start gap-6 bg-sheet p-6 text-left transition hover:bg-paper', s.done && 'opacity-60')}>
                    <span className={cn('grid size-9 place-items-center rounded-full font-mono text-[13px]', s.done ? 'bg-ok text-white' : 'border border-ink text-ink')}>
                      {s.done ? <Check className="size-4" /> : `0${i + 1}`}
                    </span>
                    <span>
                      <span className="block text-[17px] font-[650] tracking-tight">{s.label}</span>
                      <span className="mt-1 block text-[13px] text-mute">{s.sub}</span>
                    </span>
                    {!s.done && <span className="mt-auto inline-flex items-center gap-1 font-mono text-[11px] uppercase tracking-wider text-signal">Do it now <ArrowRight className="size-3 transition group-hover:translate-x-1" /></span>}
                  </button>
                </li>
              ))}
            </ol>
          </section>
        </FadeContent>
      )}

      {/* NEW ----------------------------------------------------------- */}
      <section id="new" className="scroll-mt-24">
        <div className="mb-8 flex items-end justify-between gap-6">
          <div>
            <p className="tag mb-3 text-signal">01 — New presentation</p>
            <h2 className="headline text-[44px] leading-none">Two ways in.</h2>
          </div>
          <p className="hidden max-w-[320px] text-right text-[13.5px] text-mute md:block">Nothing is spoken until you have read and approved every script.</p>
        </div>
        <div className="grid gap-6 lg:grid-cols-2">
          <FadeContent duration={0.7} className="h-full"><TopicCard /></FadeContent>
          <FadeContent duration={0.7} delay={0.12} className="h-full"><UploadCard /></FadeContent>
        </div>
      </section>

      {/* STATEMENT ---------------------------------------------------- */}
      <section className="mx-auto max-w-[980px] py-6">
        <ScrollReveal baseOpacity={0.12} enableBlur blurStrength={4} baseRotation={0} textClassName="headline text-[30px] leading-[1.18] sm:text-[40px]">
          {`Your voice is recorded, cleaned and cloned on this ${DEVICE}. Slide text only leaves it if you choose a cloud writer — and you can see exactly where it goes.`}
        </ScrollReveal>
      </section>

      {/* RECENT ------------------------------------------------------- */}
      {projects.length > 0 && (
        <section>
          <div className="mb-8 flex items-end justify-between">
            <div>
              <p className="tag mb-3 text-signal">02 — On the shelf</p>
              <h2 className="headline text-[44px] leading-none">Recent decks</h2>
            </div>
            <Link to="/studio" className="btn-text">All presentations <ArrowRight className="size-3.5" /></Link>
          </div>
          <ProjectGrid items={projects.slice(0, 6)} />
        </section>
      )}
    </div>
  )
}
