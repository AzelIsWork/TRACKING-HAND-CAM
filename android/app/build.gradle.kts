import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "id.pelacaktangan"
    compileSdk = 35
    defaultConfig {
        applicationId = "id.pelacaktangan"
        minSdk = 28
        targetSdk = 35
        versionCode = 4
        versionName = "1.3"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName("debug") } // untuk dipasang sendiri, bukan Play Store
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += "task" }
    packaging {
        jniLibs {
            useLegacyPackaging = true // library asli dikompres agar APK kecil
            excludes += listOf("**/liblitertlm*.so", "**/libsherpa-onnx-c*.so") // tidak dipakai
            pickFirsts += "**/libonnxruntime.so"
        }
        resources.excludes += "META-INF/**"
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

// Model yang sama dengan versi web, supaya tidak ada dua salinan di repo.
val copyModel = tasks.register<Copy>("copyModel") {
    from(rootProject.file("../vendor/mediapipe/hand_landmarker.task"))
    into(layout.buildDirectory.dir("model"))
}

// Library dan model suara (Apache 2.0) diunduh sekali ke folder libs, lalu diperiksa keasliannya.
val sherpa = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
val voiceFiles = mapOf(
    "sherpa-onnx-1.12.26.aar" to ("$sherpa/v1.12.26/sherpa-onnx-1.12.26.aar" to "166b107c707771ceb9a97b9d02e07d47ddd116d1ae22e72aa7ffcbb1f735408f"),
    "voice/speaker.onnx" to ("$sherpa/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx" to "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5"),
    "voice/vad.onnx" to ("$sherpa/asr-models/silero_vad.onnx" to "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
)
val fetchVoice = tasks.register("fetchVoice") {
    val dir = layout.projectDirectory.dir("libs").asFile
    outputs.files(voiceFiles.keys.map { File(dir, it) })
    doLast {
        for ((name, src) in voiceFiles) {
            val f = File(dir, name)
            fun ok() = f.exists() && MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) } == src.second
            if (ok()) continue
            f.parentFile.mkdirs()
            uri(src.first).toURL().openStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            check(ok()) { "Berkas $name rusak atau berubah" }
        }
    }
}
android.sourceSets["main"].assets.srcDirs(layout.buildDirectory.dir("model"), "libs/voice")
tasks.named("preBuild") { dependsOn(copyModel, fetchVoice) }

dependencies {
    implementation(files("libs/sherpa-onnx-1.12.26.aar").builtBy(fetchVoice))
    implementation("com.google.mediapipe:tasks-vision:1.5.0")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
