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
        versionCode = 1
        versionName = "1.0"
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
            excludes += "**/liblitertlm*.so" // model bahasa, tidak dipakai pelacak tangan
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
android.sourceSets["main"].assets.srcDir(files(layout.buildDirectory.dir("model")).builtBy(copyModel))
tasks.named("preBuild") { dependsOn(copyModel) }

dependencies {
    implementation("com.google.mediapipe:tasks-vision:1.5.0")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
