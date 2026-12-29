import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Gizli bilgiler: yayin.ornek.properties dosyasına bakın
val secret = Properties().apply { rootProject.file("yayin.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }
fun secret(name: String) = secret.getProperty(name).orEmpty().trim()

val uploadKey = file("yukleme.keystore").takeIf { it.exists() && secret("anahtarParola").isNotEmpty() }

// Google'ın herkese açık deneme kimlikleri: https://developers.google.com/admob/android/test-ads
val testApp = "ca-app-pub-3940256099942544~3347511713"
val testBanner = "ca-app-pub-3940256099942544/9214589741"
val realAds = secret("admobUygulama").isNotEmpty() && secret("admobSerit").isNotEmpty()
val forPlay = gradle.startParameter.taskNames.any { "bundle" in it.lowercase() }
require(realAds || !forPlay || gradle.startParameter.taskNames.none { "assemble" in it.lowercase() }) {
    "AdMob kimlikleri boşken APK ve Play paketi ayrı ayrı derlenmeli (Play paketinde reklam kapalıdır)"
}

android {
    namespace = "com.rdncgr.nakislik"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rdncgr.nakislik"
        minSdk = 26
        targetSdk = 36
        versionCode = 18
        versionName = "5.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    androidResources { localeFilters += listOf("en", "tr") }
    buildFeatures { buildConfig = true }

    signingConfigs {
        getByName("debug") {
            // Google Drive girişi bu anahtarın SHA-1'ine bağlıdır (bkz. GOOGLE_DRIVE_KURULUMU.md)
            val own = file("imza.keystore")
            if (own.exists()) storeFile = own
        }
        if (uploadKey != null) create("upload") {
            storeFile = uploadKey
            storePassword = secret("anahtarParola")
            keyAlias = "yukleme"
            keyPassword = secret("anahtarParola")
        }
    }

    buildTypes {
        debug {
            manifestPlaceholders["admobApp"] = testApp
            buildConfigField("String", "AD_APP", "\"$testApp\"")
            buildConfigField("String", "AD_BANNER", "\"$testBanner\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
            val app = if (realAds) secret("admobUygulama") else testApp
            // Deneme reklamı mağazaya çıkmasın: kimlik girilmemişse Play paketinde reklam kapalıdır
            val banner = if (realAds) secret("admobSerit") else if (forPlay) "" else testBanner
            manifestPlaceholders["admobApp"] = app
            buildConfigField("String", "AD_APP", "\"$app\"")
            buildConfigField("String", "AD_BANNER", "\"$banner\"")
        }
    }

    bundle { language { enableSplit = false } } // dil uygulamanın içinden seçilebiliyor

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
    // Reklam ve reklam rızası (GDPR)
    implementation("com.google.android.libraries.ads.mobile.sdk:ads-mobile-sdk:1.7.0")
    implementation("com.google.android.ump:user-messaging-platform:4.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
