plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("io.github.takahirom.roborazzi")
}

// The release key lives outside the repo and the cloud: ~/.secrets/music-android.jks, its
// password in music-android.pass. Without them, release builds come out unsigned.
val secrets = File(System.getProperty("user.home"), ".secrets")
val releaseKey = File(secrets, "music-android.jks")
val releasePassword = File(secrets, "music-android.pass")

android {
    namespace = "local.music.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "local.music.android"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    androidResources {
        localeFilters += listOf("en", "pt-rBR")
        generateLocaleConfig = true
    }
    signingConfigs {
        if (releaseKey.exists() && releasePassword.exists()) {
            create("release") {
                storeFile = releaseKey
                storePassword = releasePassword.readText().trim()
                keyAlias = "music"
                keyPassword = storePassword
            }
        }
    }
    buildTypes {
        debug {
            // Installs beside the release, never over it.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources.excludes += listOf("META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,LICENSE*,NOTICE*}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
    testOptions {
        unitTests {
            // Robolectric draws the screenshot tests with the app's own resources.
            isIncludeAndroidResources = true
            all {
                it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
                it.maxHeapSize = "2g"
            }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // The player, its controls for other apps, and streams from the net.
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    // Reads the lyrics that are written into a file.
    implementation("androidx.media3:media3-inspector:1.11.2")
    testImplementation(kotlin("test-junit"))
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    // Screenshot tests of the main screens (src/test/screenshots), drawn on the JVM.
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.83.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.83.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("com.google.android.material:material:1.14.0")
}
