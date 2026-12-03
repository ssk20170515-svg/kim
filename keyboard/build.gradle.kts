plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kim.keyboard"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kim.keyboard"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "1.20"
    }

    signingConfigs {
        // PodLink 와 같은 고정 디버그 키: 새 APK 를 지우지 않고 덮어 설치
        getByName("debug") {
            storeFile = rootProject.file("app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        // 배포용: 안 쓰는 코드·리소스를 빼고 최적화해서 작고 빠르게
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 같은 키로 서명 → 예전 버전 위에 그대로 덮어 설치
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            // 앱에 필요 없는 라이선스·메타 파일은 빼서 용량 줄임
            excludes += setOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/INDEX.LIST", "META-INF/*.version", "META-INF/*.kotlin_module",
                "kotlin/**", "DebugProbesKt.bin",
            )
        }
    }
}

dependencies {
    // 폰 안 무료 AI (Gemini Nano) 맞춤법
    implementation("com.google.mlkit:genai-proofreading:1.0.0-beta1")
    testImplementation("junit:junit:4.13.2")
}
