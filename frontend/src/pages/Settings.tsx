import { Cpu, Globe, KeyRound, Lock, PlugZap, RefreshCw, Save } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import ElasticSlider from '@/components/reactbits/ElasticSlider'
import GlareHover from '@/components/reactbits/GlareHover'
import { Badge } from '@/components/ui/badge'
import { SegmentedControl } from '@/components/ui/segmented-control'
import { Switch } from '@/components/ui/switch'
import { PageHeader, Section, Spinner } from '@/components/app/Page'
import { api, type Settings } from '@/lib/api'
import { useData } from '@/lib/data'
import { Link } from '@/lib/router'
import { useToast } from '@/lib/toast'
import { cn, DEVICE, PHONE } from '@/lib/utils'

const PRESETS = [
  { name: 'OpenAI', url: 'https://api.openai.com/v1' },
  { name: 'OpenRouter', url: 'https://openrouter.ai/api/v1' },
  { name: 'Groq', url: 'https://api.groq.com/openai/v1' },
  { name: 'Together', url: 'https://api.together.xyz/v1' },
  { name: 'Ollama', url: 'http://localhost:11434/v1' },
  { name: 'LM Studio', url: 'http://localhost:1234/v1' },
  { name: 'vLLM', url: 'http://localhost:8000/v1' },
]

const PROVIDERS = [
  { value: 'local', name: `On this ${DEVICE}`, sub: 'Gemma 4 E2B or Qwen · private, slower', icon: Cpu },
  { value: 'nim', name: 'NVIDIA NIM', sub: 'Hosted or your own container', icon: Globe },
  { value: 'openai', name: 'OpenAI-compatible', sub: 'OpenAI, Ollama, vLLM, Groq…', icon: PlugZap },
] as const

function Endpoint({ kind, s, set }: { kind: 'nim' | 'openai'; s: Settings; set: (f: (s: Settings) => Settings) => void }) {
  const c = s.writer[kind]
  const [models, setModels] = useState<string[] | null>(null)
  const [loading, setLoading] = useState(false)
  const [test, setTest] = useState<{ ok: boolean; text: string } | null>(null)
  const [filter, setFilter] = useState('')
  const notify = useToast()
  const upd = (v: Partial<typeof c>) => set((x) => ({ ...x, writer: { ...x.writer, [kind]: { ...x.writer[kind], ...v } } }))
  const body = { provider: kind, base_url: c.base_url, api_key: c.api_key }
  const load = async () => {
    setLoading(true)
    try { const r = await api.providerModels(body); setModels(r.models); if (!r.models.length) notify('No models listed', 'Type the model name instead.', 'info') }
    catch (e: any) { notify('Could not list models', e.message, 'error') } finally { setLoading(false) }
  }
  const run = async () => {
    setTest(null); setLoading(true)
    try { const r = await api.providerTest({ ...body, model: c.model }); setTest({ ok: true, text: `Connected. The model answered in ${r.seconds.toFixed(1)} s.` }) }
    catch (e: any) { setTest({ ok: false, text: e.message }) } finally { setLoading(false) }
  }
  const shown = (models ?? []).filter((m) => m.toLowerCase().includes(filter.toLowerCase())).slice(0, 80)
  return (
    <div className="space-y-5">
      {kind === 'openai' && (
        <div className="flex flex-wrap gap-1.5">
          {PRESETS.map((p) => <button key={p.name} onClick={() => { upd({ base_url: p.url }); setModels(null) }} className={cn('pill', c.base_url === p.url && '!border-ink !bg-ink !text-paper')}>{p.name}</button>)}
        </div>
      )}
      <div className="grid gap-4 md:grid-cols-2">
        <div><label className="label">Endpoint URL</label><input className="field font-mono text-[13px]" value={c.base_url} onChange={(e) => upd({ base_url: e.target.value })} placeholder="https://…/v1" /></div>
        <div>
          <label className="label flex items-center gap-1.5"><KeyRound className="size-3" /> API key {c.key_from_env && <Badge tone="info" size="sm">from environment</Badge>}</label>
          <input className="field font-mono text-[13px]" type="password" autoComplete="off" value={c.api_key} onChange={(e) => upd({ api_key: e.target.value })}
            placeholder={kind === 'nim' ? 'nvapi-…' : 'sk-… (empty for local servers)'} />
        </div>
      </div>
      <div>
        <label className="label">Model</label>
        <div className="flex gap-2">
          <input className="field font-mono text-[13px]" value={c.model} onChange={(e) => upd({ model: e.target.value })} placeholder={kind === 'nim' ? 'e.g. a Nemotron, Llama or Qwen model' : 'e.g. gpt-4.1-mini or llama3.1'} />
          <button className="btn-line shrink-0" onClick={load} disabled={loading}>{loading ? <Spinner /> : <RefreshCw className="size-4" />} Load list</button>
        </div>
        {models && models.length > 0 && (
          <div className="mt-2 rounded-[12px] border border-rule bg-paper p-2">
            <input className="field mb-2 h-9 py-1 text-[13px]" placeholder={`Filter ${models.length} models…`} value={filter} onChange={(e) => setFilter(e.target.value)} />
            <div className="max-h-52 overflow-y-auto">
              {shown.map((m) => <button key={m} onClick={() => upd({ model: m })} className={cn('block w-full truncate rounded-[8px] px-2.5 py-1.5 text-left font-mono text-[12.5px] transition hover:bg-tape', m === c.model && 'bg-ink text-paper hover:bg-ink')}>{m}</button>)}
            </div>
          </div>
        )}
      </div>
      <div className="flex flex-wrap items-center gap-3">
        <button className="btn-line" onClick={run} disabled={loading || !c.model}><PlugZap className="size-4" /> Test connection</button>
        {test && <span className={cn('flex items-center gap-2 text-[13px]', test.ok ? 'text-ok' : 'text-bad')}><span className={cn('lamp', test.ok ? 'bg-ok' : 'bg-bad')} />{test.text}</span>}
      </div>
      {kind === 'nim' && <p className="text-[12.5px] text-mute">Get a free key at build.nvidia.com, or point the URL at your own NIM container. Models change over time, so load the live list.</p>}
    </div>
  )
}

export default function SettingsPage() {
  const { settings, status, refresh } = useData()
  const [s, setS] = useState<Settings | null>(null)
  const [saving, setSaving] = useState(false)
  const notify = useToast()
  useEffect(() => { if (settings && !s) setS(structuredClone(settings)) }, [settings, s])
  const dirty = useMemo(() => s && settings && JSON.stringify(s) !== JSON.stringify(settings), [s, settings])
  if (!s) return <Spinner />
  const p = s.writer.provider
  const set = (f: (x: Settings) => Settings) => setS((x) => (x ? f(x) : x))
  const local = status?.models.filter((m) => m.kind === 'writer') ?? []
  const host = p === 'local' ? null : (() => { try { return new URL(s.writer[p].base_url).hostname } catch { return '' } })()
  const isLocalHost = !host || ['localhost', '127.0.0.1'].includes(host)
  const privateRun = p === 'local' || isLocalHost

  const save = async () => {
    setSaving(true)
    try { const r = await api.saveSettings(s); setS(structuredClone(r.settings)); await refresh(); notify('Settings saved', r.writer.label, 'ok') }
    catch (e: any) { notify('Could not save', e.message, 'error') } finally { setSaving(false) }
  }

  return (
    <div className="space-y-8 pb-28">
      <PageHeader index="04" tag="Settings" title="Settings" sub={`Choose who writes the slides. Your voice is always cloned on this ${DEVICE}, whatever you pick here.`} />

      <Section index="A" title="Writer" desc={`Writes outlines and per-slide scripts. Local keeps everything here; NIM and OpenAI-compatible endpoints are faster on slow ${PHONE ? 'phones' : 'laptops'} and can run much larger models.`}>
        <div className="grid gap-3 md:grid-cols-3">
          {PROVIDERS.map(({ value, name, sub, icon: Icon }) => {
            const on = p === value
            return (
              <GlareHover key={value} width="100%" height="100%" background={on ? '#151311' : '#f2eee5'} borderRadius="14px" borderColor={on ? '#151311' : 'rgb(21 19 17 / 0.11)'}
                glareColor={on ? '#ff4f1f' : '#151311'} glareOpacity={on ? 0.35 : 0.06} glareSize={240} className="w-full !place-items-stretch">
                <button onClick={() => set((x) => ({ ...x, writer: { ...x.writer, provider: value } }))} aria-pressed={on}
                  className={cn('flex w-full items-start gap-3 p-4 text-left', on ? 'text-paper' : 'text-ink')}>
                  <Icon className={cn('mt-0.5 size-4 shrink-0', on ? 'text-signal' : 'text-mute')} />
                  <span><span className="block text-[15px] font-[640]">{name}</span><span className={cn('mt-0.5 block text-[12.5px]', on ? 'text-paper/60' : 'text-mute')}>{sub}</span></span>
                </button>
              </GlareHover>
            )
          })}
        </div>

        <div className="mt-7">
          {p === 'local' ? (
            <div className="grid gap-3 sm:grid-cols-2">
              {local.map((m) => (
                <button key={m.key} disabled={!m.installed} onClick={() => set((x) => ({ ...x, writer: { ...x.writer, local_model: m.key } }))}
                  className={cn('flex items-start gap-3 rounded-[12px] border p-4 text-left transition disabled:opacity-50', s.writer.local_model === m.key ? 'border-ink bg-paper' : 'border-rule hover:border-rule-2')}>
                  <span className={cn('mt-1 grid size-4 shrink-0 place-items-center rounded-full border', s.writer.local_model === m.key ? 'border-signal' : 'border-rule-2')}>{s.writer.local_model === m.key && <span className="size-2 rounded-full bg-signal" />}</span>
                  <span><span className="block text-[14.5px] font-[600]">{m.label}</span>
                    <span className="mt-1 block text-[12.5px] text-mute">{m.installed ? 'Downloaded' : <>Not downloaded · <Link to="/models" className="underline">get it</Link></>}</span></span>
                </button>
              ))}
            </div>
          ) : <Endpoint key={p} kind={p} s={s} set={set} />}
        </div>

        <div className="mt-8 grid gap-6 border-t border-rule pt-6 md:grid-cols-2">
          <div>
            <div className="label flex justify-between"><span>Creativity</span><span className="font-mono text-ink">{s.writer.temperature.toFixed(1)}</span></div>
            <div className="pt-2">
              <ElasticSlider value={s.writer.temperature * 10} startingValue={0} maxValue={10} isStepped stepSize={1} valuePosition="none" leftIcon={null} rightIcon={null}
                onChange={(v) => set((x) => ({ ...x, writer: { ...x.writer, temperature: Math.round(v) / 10 } }))}
                trackColor="#e8e2d5" rangeColor="#151311" thumbColor="#ff4f1f" ariaLabel="Creativity" className="!w-full" />
            </div>
            <p className="mt-2 text-[12.5px] text-mute">Lower is steadier and more factual. 0.5 suits most lessons.</p>
          </div>
          <div className={cn('flex gap-3 self-start rounded-[12px] p-4 text-[13px]', privateRun ? 'bg-ok-soft text-ok' : 'bg-warn-soft text-warn')}>
            {privateRun ? <Lock className="size-4 shrink-0" /> : <Globe className="size-4 shrink-0" />}
            <span>{privateRun ? `Slide text stays on this ${DEVICE}.` : <>Slide text and scripts are sent to <b>{host}</b> to be written. Voice recordings and audio never leave this {DEVICE}.</>}</span>
          </div>
        </div>
      </Section>

      <Section index="B" title="Voice" desc="Defaults for new voices and narration. Each presentation can override them.">
        <div className="grid gap-6 md:grid-cols-2">
          <div>
            <label className="label">Noise removal for new voices</label>
            <SegmentedControl size="sm" options={['auto', 'off', 'light', 'standard', 'strong'].map((v) => ({ value: v, label: v[0].toUpperCase() + v.slice(1) }))} value={s.voice.clean_level} onChange={(v) => set((x) => ({ ...x, voice: { ...x.voice, clean_level: v } }))} />
            <p className="mt-2 text-[12.5px] text-mute">Auto measures the noise and picks a level. Strong can thin the voice; keep it for very noisy rooms.</p>
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div><label className="label">Voice model</label>
              <select className="field" value={s.voice.engine} onChange={(e) => set((x) => ({ ...x, voice: { ...x.voice, engine: e.target.value } }))}><option value="turbo">Turbo</option><option value="nano">Nano</option></select></div>
            <div><label className="label">Takes per sentence</label>
              <select className="field" value={s.voice.takes} onChange={(e) => set((x) => ({ ...x, voice: { ...x.voice, takes: Number(e.target.value) } }))}>{[1, 2, 3].map((n) => <option key={n}>{n}</option>)}</select></div>
          </div>
        </div>
      </Section>

      <Section index="C" title="Exported decks" desc="How finished presentations behave.">
        <div className="grid gap-6 md:grid-cols-3 md:items-center">
          <Switch label="Add an “AI-generated narration” label" checked={s.deck.label} onChange={(e) => set((x) => ({ ...x, deck: { ...x.deck, label: e.target.checked } }))} />
          {!PHONE && <Switch label="Also make an MP4" checked={s.deck.video} onChange={(e) => set((x) => ({ ...x, deck: { ...x.deck, video: e.target.checked } }))} />}
          <div>
            <div className="label flex justify-between"><span>Silent slides last</span><span className="font-mono text-ink">{s.deck.silent_seconds} s</span></div>
            <div className="pt-2">
              <ElasticSlider value={s.deck.silent_seconds} startingValue={1} maxValue={30} isStepped stepSize={1} valuePosition="none" leftIcon={null} rightIcon={null}
                onChange={(v) => set((x) => ({ ...x, deck: { ...x.deck, silent_seconds: Math.round(v) } }))}
                trackColor="#e8e2d5" rangeColor="#151311" thumbColor="#ff4f1f" ariaLabel="Seconds for silent slides" className="!w-full" />
            </div>
          </div>
        </div>
      </Section>

      <div className={cn('fixed inset-x-0 bottom-6 z-30 flex justify-center transition', dirty ? 'translate-y-0 opacity-100' : 'pointer-events-none translate-y-4 opacity-0')}>
        <div className="flex items-center gap-2 rounded-full bg-ink p-1.5 pl-5 text-paper shadow-[0_20px_50px_-20px_rgb(21_19_17/0.6)]">
          <span className="mr-2 flex items-center gap-2 font-mono text-[11.5px] uppercase tracking-wider"><span className="lamp animate-lamp bg-signal" />Unsaved</span>
          <button className="btn-text h-9 text-paper/70 hover:text-paper" onClick={() => settings && setS(structuredClone(settings))}>Discard</button>
          <button className="btn-signal h-9" onClick={save} disabled={saving}>{saving ? <Spinner /> : <Save className="size-4" />} Save</button>
        </div>
      </div>
    </div>
  )
}
