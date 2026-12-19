package app.localslide.core

import java.io.File

/** Runs the phone server on a computer with test engines, for trying the interface: gradle :core:runDev */
fun main(args: Array<String>) {
    val home = File(args.getOrElse(0) { System.getProperty("java.io.tmpdir") + "/ls-dev" }); home.mkdirs()
    val fake = FakePlatform(); Home.init(home, fake)
    Llm.override = FakeWriter()
    for (k in listOf("checker", "listener", "cleaner", "turbo")) { Catalog.path(k).mkdirs(); File(Catalog.path(k), ".complete").writeText("dev") }
    val dist = File(args.getOrElse(1) { "../frontend/dist" })
    val s = Server(args.getOrElse(2) { "7870" }.toInt(), { p -> File(dist, p).takeIf { it.isFile && it.canonicalPath.startsWith(dist.canonicalPath) }?.inputStream() }, token = "dev")
    s.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, false)
    println("LocalSlide dev server: ${s.startUrl}")
}
