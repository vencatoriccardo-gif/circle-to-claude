plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.circletoclaude"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.circletoclaude"
        minSdk = 30          // Android 11+ (needed for accessibility screenshots)
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt() // grows with every build
        versionName = "2.0"
    }

    // One fixed key for every build, so a new version installs over the old one.
    signingConfigs {
        getByName("debug") {
            storeFile = file("panda-lens.keystore")
            storePassword = "pandalens"
            keyAlias = "pandalens"
            keyPassword = "pandalens"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")   // only for FileProvider
}
