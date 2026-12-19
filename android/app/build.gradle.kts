import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---------- third-party native code, pinned by SHA-256 (downloaded, never committed) ----------
val thirdParty = rootProject.layout.projectDirectory.dir("third_party").asFile
data class Dep(val name: String, val url: String, val sha256: String)
val deps = listOf(
    Dep("sherpa-onnx-2.0.4.aar", "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar",
        "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"),
    Dep("onnxruntime-android-1.28.0.aar", "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.28.0/onnxruntime-android-1.28.0.aar",
        "f351a0638696f54b35184290dbc001d66daae17281ad0b548d2c70347d53b8a9"),
    Dep("llama_cpp_python-0.3.38.tar.gz", "https://files.pythonhosted.org/packages/6c/50/e3eba8a25c3927659da15d80bdc3f5ce8692f4f7cda16eeabde5185e1164/llama_cpp_python-0.3.38.tar.gz",
        "0570c9736b5e2a239b651da18687238eeba7fc2369dcdfd8cbb009dc1321e23f"),
)

fun sha256(f: File): String {
    val d = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
    return d.digest().joinToString("") { "%02x".format(it) }
}

val fetchThirdParty by tasks.registering {
    description = "Download and unpack sherpa-onnx, ONNX Runtime headers and llama.cpp"
    outputs.dir(thirdParty)
    doLast {
        thirdParty.mkdirs()
        for (d in deps) {
            val f = File(thirdParty, d.name)
            if (!f.exists() || sha256(f) != d.sha256) {
                logger.lifecycle("Downloading ${d.name}")
                URI(d.url).toURL().openStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                check(sha256(f) == d.sha256) { "Checksum mismatch for ${d.name}" }
            }
        }
        val sherpa = File(thirdParty, "sherpa")
        if (!File(sherpa, "jni/arm64-v8a/libonnxruntime.so").exists()) project.copy { from(zipTree(File(thirdParty, deps[0].name))); into(sherpa) }
        val ort = File(thirdParty, "onnxruntime")
        if (!File(ort, "headers/onnxruntime_cxx_api.h").exists()) project.copy { from(zipTree(File(thirdParty, deps[1].name))) { include("headers/**") }; into(ort) }
        if (!File(thirdParty, "llama_cpp_python-0.3.38/vendor/llama.cpp/CMakeLists.txt").exists())
            project.copy { from(tarTree(resources.gzip(File(thirdParty, deps[2].name)))) { include("llama_cpp_python-0.3.38/vendor/llama.cpp/**") }; into(thirdParty) }
    }
}

// ---------- the web interface, built by `npm run build` in ../frontend ----------
val webDist = rootProject.layout.projectDirectory.dir("../frontend/dist").asFile
val copyWeb by tasks.registering(Copy::class) {
    from(webDist); into(layout.buildDirectory.dir("generated/web/web"))
    doFirst { check(File(webDist, "index.html").exists()) { "Build the web interface first: cd frontend && npm run build" } }
}

android {
    namespace = "app.localslide"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "app.localslide"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild { cmake {
            arguments += listOf("-DTHIRD_PARTY=${thirdParty.absolutePath}", "-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
            // llama.cpp picks its CPU backend at run time, one library per arm64 feature level
            targets += listOf("localslide") + listOf("8.0_1", "8.2_1", "8.2_2", "8.6_1", "9.0_1", "9.2_1", "9.2_2").map { "ggml-cpu-android_armv$it" }
        } }
    }

    signingConfigs {
        // Release builds are signed with a local key when one is configured (see android/README.md);
        // otherwise the debug key is used so the APK still installs.
        create("local") {
            val ks = rootProject.file("keystore.properties")
            if (ks.exists()) {
                val p = Properties().apply { ks.inputStream().use { load(it) } }
                storeFile = rootProject.file(p.getProperty("storeFile")); storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias"); keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (rootProject.file("keystore.properties").exists()) signingConfigs.getByName("local") else signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.4" } }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/web"))

    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        jniLibs { useLegacyPackaging = true; pickFirsts += listOf("**/libonnxruntime.so", "**/libc++_shared.so") }
        resources { excludes += listOf("META-INF/*.kotlin_module") }
    }
    androidResources { noCompress += listOf("onnx", "gguf") }
}

tasks.named("preBuild") { dependsOn(fetchThirdParty, copyWeb) }
tasks.configureEach { if (name.startsWith("configureCMake") || name.startsWith("buildCMake")) dependsOn(fetchThirdParty) }

dependencies {
    implementation(project(":core"))
    implementation(files(File(thirdParty, "sherpa-onnx-2.0.4.aar")))
}
