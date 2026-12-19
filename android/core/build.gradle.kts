// Everything that does not need Android: the HTTP API, jobs, projects, PowerPoint files, audio maths.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("org.jetbrains.kotlin.jvm"); `java-library` }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    api("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.0.21")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.32.0")
}

tasks.test { maxHeapSize = "2g"; testLogging { events("passed", "failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }

tasks.register<JavaExec>("runDev") {
    description = "Serve the web interface from the Kotlin server with test engines"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.localslide.core.DevMainKt")
    args = listOf(System.getProperty("ls.home", "/tmp/ls-dev"), rootProject.file("../frontend/dist").path, System.getProperty("ls.port", "7870"))
}
