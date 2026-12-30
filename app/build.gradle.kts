plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.ibd_tools.ibdhealth"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.ibd_tools.ibdhealth"
        minSdk = 34          // Health Connect is part of the system since Android 14
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // plain literals: F-Droid reads them as text; raise both for every release, add changelogs/<versionCode>.txt and tag v<versionName>
        versionCode = 11
        versionName = "1.10"
        // only the app's own languages (see res/xml/locales_config.xml); drops library translations
        androidResources { localeFilters += listOf("en", "de") }
        ndk {
            abiFilters += "arm64-v8a"   // phones and tablets; an x86 emulator needs "x86_64" added here
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    buildFeatures { compose = true }
    // no dependency block encrypted for Google in the APK signature (F-Droid rejects it)
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/licenseAssets"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

// The tests read the tables from src/main/assets; without this Gradle would skip them when only a table changed
tasks.withType<Test>().configureEach { inputs.dir("src/main/assets").withPropertyName("assetTables").withPathSensitivity(PathSensitivity.RELATIVE) }

// License texts and notices go into the APK (assets/licenses/), shown on the license page
val licenseAssets = tasks.register<Sync>("licenseAssets") {
    from(rootProject.file("LICENSES"))
    from(rootProject.file("THIRD_PARTY_NOTICES.md"))
    into(layout.buildDirectory.dir("generated/licenseAssets/licenses"))
}
tasks.named("preBuild") { dependsOn(licenseAssets) }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.health.connect.client.feature.ExperimentalPersonalHealthRecordApi",
            "-opt-in=androidx.health.connect.client.feature.ExperimentalFeatureAvailabilityApi",
        )
    }
}

dependencies {
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Reads the text layer of PDFs directly (Apache-2.0, offline); scanned PDFs go through OCR
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // PDFBox-Android asks for Bouncy Castle 1.72 (encrypted PDFs); same API, newer security fixes
    constraints { for (m in listOf("bcprov", "bcpkix", "bcutil")) implementation("org.bouncycastle:$m-jdk15to18:1.87") }
    // Offline OCR: PaddleOCR PP-OCRv5 mobile on ONNX Runtime (MIT / Apache-2.0)
    // Do not bump to >= 1.29 unchecked: those AARs add Microsoft telemetry and the INTERNET permission
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.24.3")
    implementation("androidx.documentfile:documentfile:1.0.1")
    // Built-in document scanner (CameraX, no Google Play Services)
    val cameraX = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
    implementation("com.google.guava:guava:33.4.0-android")   // ListenableFuture used by the CameraX API (plain Java library)
    implementation("androidx.concurrent:concurrent-futures:1.2.0")

    // org.json is built into Android but only a stub in JVM unit tests → real implementation
    testImplementation("org.json:json:20260814")
    testImplementation("junit:junit:4.13.2")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
