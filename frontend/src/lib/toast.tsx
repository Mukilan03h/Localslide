// App-wide notices, shown with AffectUI's NotificationStack.
import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react'
import { NotificationStack, type Notice } from '@/components/ui/notification-stack'

type Kind = 'ok' | 'error' | 'info'
type Ctx = { notify: (title: string, text?: string, kind?: Kind, action?: Notice['action']) => void }
const ToastContext = createContext<Ctx | null>(null)

export function ToastProvider({ children }: { children: ReactNode }) {
  const [notices, setNotices] = useState<Notice[]>([])
  const dismiss = useCallback((n: Notice) => setNotices((cur) => cur.filter((x) => x.id !== n.id)), [])
  const notify = useCallback((title: string, text = '', kind: Kind = 'info', action?: Notice['action']) => {
    const id = Math.random().toString(36).slice(2)
    const n: Notice = { id, title, text, badge: kind === 'error' ? 'Problem' : kind === 'ok' ? 'Done' : 'Note', pattern: kind === 'error' ? 'rays' : kind === 'ok' ? 'orbit' : 'grid', action }
    setNotices((cur) => [n, ...cur].slice(0, 4))
    setTimeout(() => setNotices((cur) => cur.filter((x) => x.id !== id)), kind === 'error' ? 12000 : 6000)
  }, [])
  const value = useMemo(() => ({ notify }), [notify])
  return (
    <ToastContext.Provider value={value}>
      {children}
      {notices.length > 0 && (
        <div className="fixed right-5 bottom-5 z-50 w-[360px] max-w-[calc(100vw-2rem)]">
          <NotificationStack notices={notices} onDismiss={dismiss} />
        </div>
      )}
    </ToastContext.Provider>
  )
}

export function useToast() {
  const c = useContext(ToastContext)
  if (!c) throw new Error('useToast outside ToastProvider')
  return c.notify
}
