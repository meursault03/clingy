import java.net.URI

plugins {
    id("com.android.application") version "9.0.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("com.google.gms.google-services") version "4.4.2" apply false
    id("dev.detekt") version "2.0.0-alpha.8"
    id("io.github.takahirom.roborazzi") version "1.82.0"
}

if (listOf("google-services.json", "src/debug/google-services.json", "src/release/google-services.json")
        .any { file(it).exists() }
) {
    apply(plugin = "com.google.gms.google-services")
}

val versionMajor = 0
val versionMinor = 4
val versionPatch = 1

android {
    namespace = "app.clingy"
    compileSdk = 36
    val rawSyncWorkerUrl = (System.getenv("CLINGY_SYNC_WORKER_URL") ?: "").trim().trimEnd('/')
    val syncWorkerUrl = if (rawSyncWorkerUrl.isEmpty()) {
        ""
    } else {
        val uri = runCatching { URI(rawSyncWorkerUrl) }.getOrNull()
        if (uri == null ||
            rawSyncWorkerUrl.any { it.isWhitespace() || it.isISOControl() } ||
            uri.scheme != "https" ||
            uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null ||
            uri.rawQuery != null ||
            uri.rawFragment != null
        ) {
            throw org.gradle.api.GradleException("CLINGY_SYNC_WORKER_URL must be empty or a valid https:// origin URL")
        }
        rawSyncWorkerUrl.replace("\\", "\\\\").replace("\"", "\\\"")
    }
    defaultConfig {
        applicationId = "app.clingy"
        minSdk = 26
        targetSdk = 36
        versionCode = (versionMajor * 1_000_000) + (versionMinor * 10_000) + (versionPatch * 100)
        versionName = "$versionMajor.$versionMinor.$versionPatch"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SYNC_WORKER_URL", "\"$syncWorkerUrl\"")
    }
    val keystorePath = System.getenv("KEYSTORE_PATH")
    val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
    val keyAlias = System.getenv("KEY_ALIAS")
    val keyPassword = System.getenv("KEY_PASSWORD")
    val hasReleaseSigning = !keystorePath.isNullOrBlank() &&
        !keystorePassword.isNullOrBlank() &&
        !keyAlias.isNullOrBlank() &&
        !keyPassword.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.jvmArgs("--enable-native-access=ALL-UNNAMED")
            }
        }
    }
}

roborazzi {
    outputDir.set(file("src/test/snapshots"))
}

detekt {
    config.setFrom(rootProject.file("detekt.yml"))
    buildUponDefaultConfig = false
    allRules = false
}

dependencies {
    val compose = platform("androidx.compose:compose-bom:2025.12.00")
    val firebase = platform("com.google.firebase:firebase-bom:33.12.0")
    implementation(compose)
    implementation(firebase)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.datastore:datastore-preferences:1.1.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.1")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(compose)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.82.0")
    androidTestImplementation(compose)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
