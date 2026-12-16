plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.samlist"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.samlist"
        minSdk = 26
        targetSdk = 36
        versionCode = (project.findProperty("samlistVersionCode") as String?)?.toIntOrNull() ?: 10601
        versionName = (project.findProperty("samlistVersionName") as String?)?.takeIf { it.isNotBlank() } ?: "1.6.1"

        val dropboxAppKey = (System.getenv("DROPBOX_APP_KEY") ?: "").replace("\"", "")
        buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropboxAppKey\"")
        // Relay (share links + live sync). Override for local testing, e.g. SAMLIST_SYNC_URL=http://localhost:8787 + `adb reverse tcp:8787 tcp:8787`
        val syncUrl = (System.getenv("SAMLIST_SYNC_URL")?.takeIf { it.isNotBlank() } ?: "https://sync.samlist.app")
            .trimEnd('/').replace("\"", "")
        buildConfigField("String", "SYNC_URL", "\"$syncUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseKeystorePath = System.getenv("SAMLIST_KEYSTORE_PATH")
    val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() && file(releaseKeystorePath).exists()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = System.getenv("SAMLIST_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SAMLIST_KEY_ALIAS")
                keyPassword = System.getenv("SAMLIST_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.play.services.auth)
    implementation(libs.play.services.location)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.ui.tooling)
}
