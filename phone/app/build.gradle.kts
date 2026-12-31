plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.urujlabs.linkwand"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.urujlabs.linkwand"
        minSdk = 29
        targetSdk = 35
        versionCode = (project.findProperty("buildNumber") as String?)?.toInt() ?: 1
        versionName = "0.$versionCode"
        testInstrumentationRunner = "com.urujlabs.linkwand.E2e"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
            // Only so that tests can install it. The file people get is signed again, with a key that is never in this
            // repository.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // The tests run against the very same build that goes on phones.
    testBuildType = "release"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = false }
    packaging { resources.excludes += setOf("META-INF/**", "kotlin/**", "DebugProbesKt.bin") }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Apart from Android and Kotlin the app uses one library: the one that reads the pairing code.
dependencies {
    implementation("com.google.zxing:core:3.5.3")
}
