plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vp3viewer.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vp3viewer.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "4.1.1"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        getByName("debug") {
            // Google Drive girişi bu anahtarın SHA-1'ine bağlıdır (bkz. README)
            val own = file("imza.keystore")
            if (own.exists()) storeFile = own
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
    // ZIP, RAR, RAR5 ve 7z okumak için
    implementation("me.zhanghai.android.libarchive:library:1.1.6")
    implementation("com.google.android.material:material:1.12.0")
    // Google Drive izni (OAuth) için; yükleme Drive REST ile yapılır
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
