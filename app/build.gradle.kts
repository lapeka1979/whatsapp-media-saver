plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "de.oli.wagruppe"
    compileSdk = 34

    defaultConfig {
        applicationId = "de.oli.wagruppe"
        minSdk = 29
        targetSdk = 34
        versionCode = 8
        versionName = "3.5"
    }

    signingConfigs {
        getByName("debug") {
            // Fester Schlüssel im Projekt, damit spätere Updates sich über die alte Version installieren lassen
            storeFile = rootProject.file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
