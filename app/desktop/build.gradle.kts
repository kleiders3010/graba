plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

sourceSets["main"].kotlin.srcDir("../shared/src")

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    // Dispatchers.Main on the desktop (the jobs run their screen updates there); same version as coroutines-core
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("net.java.dev.jna:jna:5.19.1")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.compose.ui:ui-test-junit4:1.12.1")
    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "com.jurisgames.graba.desktop.MainKt"
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
            packageName = "Graba"
            packageVersion = "1.0.0"
            vendor = "Juris Games"
            description = "Record and get the words, on your own device"
            modules("jdk.unsupported")
            fileAssociation(mimeType = "audio/wav", extension = "wav", description = "Sound file")
            fileAssociation(mimeType = "audio/mpeg", extension = "mp3", description = "Sound file")
            fileAssociation(mimeType = "audio/mp4", extension = "m4a", description = "Sound file")
            // scripts/package-desktop.sh puts gr_ffi here.
            appResourcesRootDir.set(layout.buildDirectory.dir("native"))
            windows {
                menuGroup = "Graba"
                perUserInstall = true
                shortcut = true
                upgradeUuid = "8e3c2a71-4b9d-4f60-a2c5-71d0e6b3f914"
            }
        }
    }
}

// Tests use the Rust library built by `scripts\with-msvc.bat cargo build -p gr-ffi`.
val rustTarget = rootDir.resolve("../target/debug")
tasks.test {
    systemProperty("jna.library.path", rustTarget.absolutePath)
    systemProperty("gr.lang", (project.findProperty("lang") as String?) ?: "en")
    systemProperty("gr.model", (project.findProperty("grModel") as String?) ?: "C:/AI/Caches/graba/ggml-base-q5_1.bin")
    systemProperty("gr.jfk", (project.findProperty("grJfk") as String?) ?: "C:/AI/Caches/graba/jfk.wav")
    systemProperty("gr.shots", (project.findProperty("shots") as String?) ?: "")
    systemProperty("gr.shots.store", (project.findProperty("store") as String?) ?: "")
}
