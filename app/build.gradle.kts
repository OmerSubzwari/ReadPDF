import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The app's version, shown in Android's app info. Change both when you release an update.
val appVersion = "0.7"
val appVersionCode = 10

// Where the signing key is and its password. This file stays on this PC and is never shared.
val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use(::load) }

// -Pemulator: a release build for trying out on the emulator, signed with the debug key.
val forEmulator = providers.gradleProperty("emulator").isPresent

base {
    archivesName = "ReadPDF-v$appVersion"
}

android {
    namespace = "com.personal.readpdf"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.personal.readpdf"
        minSdk = 28 // Android 9+
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreFile.exists()) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("password")
            keyAlias = "readpdf"
            keyPassword = keystore.getProperty("password")
        }
    }

    buildTypes {
        debug {
            ndk { abiFilters += "x86_64" } // the emulator only, for quicker installs
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (forEmulator) {
                ndk { abiFilters += "x86_64" }
                signingConfig = signingConfigs.getByName("debug")
            } else {
                ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // phones only
                signingConfig = signingConfigs.findByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = true
    }
}

// Without a key the build would quietly give an APK that no phone installs
val checkKeystore = tasks.register("checkKeystore") {
    val missing = !forEmulator && !keystoreFile.exists()
    doLast { if (missing) throw GradleException("keystore.properties is missing, so the release can't be signed. It needs two lines: storeFile=<path of the .jks file, with / instead of \\> and password=<its password>") }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkKeystore) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    // Opens, draws and searches PDFs. AGPL: the app's source must be public when it is shared.
    implementation("com.artifex.mupdf:fitz:1.28.5")

    testImplementation("junit:junit:4.13.2")
    // Android's org.json is only a stub in PC tests
    testImplementation("org.json:json:20261213")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.11.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
