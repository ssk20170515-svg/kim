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
        versionCode = 11
        versionName = "1.10"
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            // Claude SDK 의존성들이 같은 이름의 라이선스 파일을 가지고 있어서 겹침 방지
            excludes += setOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/INDEX.LIST", "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/*.version",
            )
        }
    }
}

dependencies {
    // Claude (Anthropic 공식 Java SDK)
    implementation("com.anthropic:anthropic-java:3.3.0")
    // 폰 안 무료 AI (Gemini Nano) 맞춤법
    implementation("com.google.mlkit:genai-proofreading:1.0.0-beta1")
    testImplementation("junit:junit:4.13.2")
}
