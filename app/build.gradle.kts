plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.autofill.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.autofill.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "2.1"
    }

    val fixedKs = file("autofill-debug.jks")
    signingConfigs {
        if (fixedKs.exists()) {
            create("fixedDebug") {
                storeFile = fixedKs
                storePassword = "autofill_local_pass"
                keyAlias = "autofill"
                keyPassword = "autofill_local_pass"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (fixedKs.exists()) {
                signingConfig = signingConfigs.getByName("fixedDebug")
            }
        }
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
