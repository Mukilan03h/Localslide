package app.localslide

import android.app.Application
import app.localslide.core.Home
import app.localslide.core.Engines
import app.localslide.core.Jobs
import app.localslide.core.Server
import app.localslide.core.WebRoot
import app.localslide.engine.AndroidPlatform
import java.io.FileNotFoundException

/** Starts the local server once per process. Everything stays inside the app's private storage. */
class App : Application() {
    lateinit var server: Server
        private set

    override fun onCreate() {
        super.onCreate()
        Home.init(getExternalFilesDir(null) ?: filesDir, AndroidPlatform(this))
        Jobs.onCancel = { Engines.cancelRunning() }
        val web = WebRoot { path -> try { assets.open("web/$path") } catch (e: FileNotFoundException) { null } }
        server = Server(0, web).also { it.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, false) }
    }
}
