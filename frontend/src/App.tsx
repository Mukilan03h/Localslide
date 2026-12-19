import { Shell } from '@/components/app/Shell'
import { DataProvider } from '@/lib/data'
import { JobsProvider } from '@/lib/jobs'
import { usePath } from '@/lib/router'
import { ToastProvider } from '@/lib/toast'
import Home from '@/pages/Home'
import Models from '@/pages/Models'
import ProjectPage from '@/pages/Project'
import SettingsPage from '@/pages/Settings'
import Studio from '@/pages/Studio'
import Voices from '@/pages/Voices'

function Routes() {
  const path = usePath()
  const m = path.match(/^\/studio\/(.+)$/)
  if (m) return <ProjectPage id={decodeURIComponent(m[1])} />
  if (path.startsWith('/studio')) return <Studio />
  if (path.startsWith('/voices')) return <Voices />
  if (path.startsWith('/models')) return <Models />
  if (path.startsWith('/settings')) return <SettingsPage />
  return <Home />
}

export default function App() {
  return (
    <ToastProvider>
      <JobsProvider>
        <DataProvider>
          <Shell>
            <Routes />
          </Shell>
        </DataProvider>
      </JobsProvider>
    </ToastProvider>
  )
}
