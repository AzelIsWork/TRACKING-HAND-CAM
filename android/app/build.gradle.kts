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
        versionCode = 9
        versionName = "1.8"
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
    // Opsional: menguji mesin suara sungguhan di komputer dengan library sherpa-onnx versi Linux.
    System.getenv("VOICE_JNI")?.let { dir -> testOptions.unitTests.all { it.jvmArgs("-Djava.library.path=$dir") } }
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
    "voice/speaker.onnx" to ("$sherpa/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx" to "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"),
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

// Pengenal ucapan multibahasa (PengChengStarling lewat sherpa-onnx), dikunci ke huruf Latin supaya tidak
// pernah menebak bahasa lain. Kuncinya: keluaran lapisan akhir diganti nama, lalu disambung topeng kecil
// voice/joiner_akhiran.bin yang mengeluarkannya kembali dengan nama asli (dua protobuf yang disambung akan menyatu).
val asrName = "sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10"
val fetchAsr = tasks.register("fetchAsr") {
    val libs = layout.projectDirectory.dir("libs").asFile; val own = layout.projectDirectory.dir("voice").asFile
    val out = File(libs, "ucapan/asr")
    inputs.files(File(own, "bpe.vocab"), File(own, "joiner_akhiran.bin")); outputs.dir(out)
    doLast {
        val tar = File(libs, "asr.tar.bz2")
        fun ok(): Boolean {
            if (!tar.exists()) return false
            val d = MessageDigest.getInstance("SHA-256")
            tar.inputStream().use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
            return d.digest().joinToString("") { "%02x".format(it) } == "7c970c8bbc872a863c92377f79781cbd93cf38c39bf5bbde9c54bcdc9c64054d"
        }
        if (!ok()) { libs.mkdirs(); uri("$sherpa/asr-models/$asrName.tar.bz2").toURL().openStream().use { i -> tar.outputStream().use { o -> i.copyTo(o) } } }
        check(ok()) { "Model ucapan rusak atau berubah" }
        out.deleteRecursively(); out.mkdirs()
        ant.withGroovyBuilder { "untar"("src" to tar, "dest" to temporaryDir, "compression" to "bzip2") { "patternset" { "include"("name" to "*/*.onnx"); "include"("name" to "*/tokens.txt") } } }
        val from = File(temporaryDir, asrName)
        for (n in listOf("encoder", "decoder")) from.listFiles()!!.first { it.name.startsWith(n) }.renameTo(File(out, "$n.onnx"))
        File(from, "tokens.txt").renameTo(File(out, "tokens.txt")); File(own, "bpe.vocab").copyTo(File(out, "bpe.vocab"))
        val b = from.listFiles()!!.first { it.name.startsWith("joiner") }.readBytes(); val name = "logit".toByteArray()
        val at = (0 until b.size - 6).first { i -> b[i] == 5.toByte() && name.indices.all { b[i + 1 + it] == name[it] } }
        b[at + 5] = 'x'.code.toByte()
        File(out, "joiner.onnx").writeBytes(b + File(own, "joiner_akhiran.bin").readBytes())
        temporaryDir.deleteRecursively()
    }
}
// Pengenal kata panggilan yang kecil (GigaSpeech, Apache 2.0). Ejaan "Insan" menurut model Inggris ini ada di voice/insan.txt.
val kwsName = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
val fetchKws = tasks.register("fetchKws") {
    val libs = layout.projectDirectory.dir("libs").asFile; val words = layout.projectDirectory.file("voice/insan.txt").asFile
    val out = File(libs, "ucapan/kws")
    inputs.file(words); outputs.dir(out)
    doLast {
        val tar = File(libs, "kws.tar.bz2")
        fun ok() = tar.exists() && MessageDigest.getInstance("SHA-256").digest(tar.readBytes()).joinToString("") { "%02x".format(it) } == "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a"
        if (!ok()) { libs.mkdirs(); uri("$sherpa/kws-models/$kwsName.tar.bz2").toURL().openStream().use { i -> tar.outputStream().use { o -> i.copyTo(o) } } }
        check(ok()) { "Model kata panggilan rusak atau berubah" }
        out.deleteRecursively(); out.mkdirs()
        ant.withGroovyBuilder { "untar"("src" to tar, "dest" to temporaryDir, "compression" to "bzip2") }
        val from = File(temporaryDir, kwsName); val tail = "epoch-12-avg-2-chunk-16-left-64"
        for ((a, b) in listOf("encoder-$tail.int8.onnx" to "encoder.onnx", "decoder-$tail.onnx" to "decoder.onnx", "joiner-$tail.int8.onnx" to "joiner.onnx", "tokens.txt" to "tokens.txt")) File(from, a).copyTo(File(out, b))
        words.copyTo(File(out, "insan.txt"))
        temporaryDir.deleteRecursively()
    }
}
android.sourceSets["main"].assets.srcDirs(layout.buildDirectory.dir("model"), "libs/voice", "libs/ucapan")
tasks.named("preBuild") { dependsOn(copyModel, fetchVoice, fetchAsr, fetchKws) }

dependencies {
    implementation(files("libs/sherpa-onnx-1.12.26.aar").builtBy(fetchVoice))
    implementation("com.google.mediapipe:tasks-vision:1.5.0")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
