import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProperties = Properties().apply {
    val propertiesFile = rootProject.file("local.properties")
    if (propertiesFile.exists()) {
        propertiesFile.inputStream().use(::load)
    }
}

fun configurationValue(name: String, fallback: String): String =
    (localProperties.getProperty(name) ?: System.getenv(name) ?: fallback)
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")

val sarvamApiKey = configurationValue(
    "SARVAM_API_KEY",
    "PASTE_YOUR_SARVAM_API_KEY_HERE",
)
val voipBackendUrl = configurationValue(
    "VOIP_BACKEND_URL",
    "PASTE_YOUR_HTTPS_BACKEND_URL_HERE",
)
val voipDemoKey = configurationValue(
    "VOIP_DEMO_KEY",
    "PASTE_YOUR_DEMO_KEY_HERE",
)

android {
    namespace = "com.lelekaka.sarvamstt"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lelekaka.sarvamstt"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"

        buildConfigField("String", "SARVAM_API_KEY", "\"$sarvamApiKey\"")
        buildConfigField("String", "VOIP_BACKEND_URL", "\"$voipBackendUrl\"")
        buildConfigField("String", "VOIP_DEMO_KEY", "\"$voipDemoKey\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "experience"
    productFlavors {
        create("transcribe") {
            dimension = "experience"
            applicationIdSuffix = ".transcribe"
            versionNameSuffix = "-transcribe"
            buildConfigField("String", "APP_MODE", "\"transcribe\"")
            resValue("string", "app_label", "Vaani Transcribe")
        }
        create("call") {
            dimension = "experience"
            applicationIdSuffix = ".call"
            versionNameSuffix = "-call"
            buildConfigField("String", "APP_MODE", "\"call\"")
            resValue("string", "app_label", "Vaani Call")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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
        buildConfig = true
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.twilio:voice-android:6.10.6")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
