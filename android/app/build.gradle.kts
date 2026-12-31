plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// O endereço e a chave PÚBLICA do Supabase vêm do mesmo arquivo que o app web usa: uma fonte só.
val webConfig = rootProject.file("../app/config.js").readText()
fun webConfig(key: String) = Regex("$key:\\s*'([^']+)'").find(webConfig)?.groupValues?.get(1)
    ?: error("$key não encontrado em app/config.js")

// Chave de assinatura própria (opcional, ver android/README.md). Sem ela, usa a chave de teste do Android.
val keystorePath: String? = System.getenv("PONTE_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
    namespace = "dev.jhonfit.ponte"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.jhonfit.ponte"
        minSdk = 28
        targetSdk = 36
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0.$versionCode"
        buildConfigField("String", "SUPABASE_URL", "\"${webConfig("supabaseUrl")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${webConfig("supabaseKey")}\"")
    }
    buildFeatures { buildConfig = true }

    signingConfigs {
        if (keystorePath != null) create("ponte") {
            storeFile = file(keystorePath)
            storePassword = System.getenv("PONTE_KEYSTORE_PASSWORD")
            keyAlias = "ponte"
            keyPassword = System.getenv("PONTE_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName(if (keystorePath != null) "ponte" else "debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")   // no aparelho o Android já traz esta biblioteca
}
