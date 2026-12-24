plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.paparazzi)
}

android {
    namespace = "com.ramez.inksync"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ramez.inksync"
        minSdk = 26
        targetSdk = 35
        versionCode = 38
        versionName = "0.4.9"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // No signing material is in this repository: the workflow unpacks the key from a GitHub secret
    // and passes the passwords in the environment, so a public checkout holds nothing that can sign
    // an update. One key for every build, so a new APK installs over the last one.
    signingConfigs {
        create("inksync") {
            storeFile = file(System.getenv("INKSYNC_KEYSTORE") ?: "inksync-signing.jks")
            storePassword = System.getenv("INKSYNC_STORE_PASSWORD") ?: ""
            keyAlias = System.getenv("INKSYNC_KEY_ALIAS") ?: "inksync"
            keyPassword = System.getenv("INKSYNC_KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("inksync")
        }
        release {
            signingConfig = signingConfigs.getByName("inksync")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Reading the words out of a PDF, for search. Rendering stays with the platform renderer.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation(libs.androidx.ui.tooling.preview)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
