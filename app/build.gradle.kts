plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.sahl.phone"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.sahl.phone"
        minSdk = 26
        targetSdk = 35
        // GitHub Actions run number becomes the version, so every release is newer
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "90").toInt().coerceAtLeast(90)
        versionCode = run
        versionName = "1.$run"
    }
    // Release key comes from GitHub secrets (never stored in the repo)
    val ks = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        if (ks != null) create("sahl") {
            storeFile = file(ks)
            storePassword = System.getenv("KEYSTORE_PASS")
            keyAlias = "sahl"
            keyPassword = System.getenv("KEYSTORE_PASS")
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (ks != null) signingConfigs.getByName("sahl") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
