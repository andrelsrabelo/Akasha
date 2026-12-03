import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Lê SUPABASE_URL / SUPABASE_ANON_KEY do .env do projeto (raiz acima) ou do local.properties.
fun loadSecrets(): Map<String, String> {
    val result = mutableMapOf<String, String>()
    val envFile = rootProject.file("../.env")
    if (envFile.exists()) {
        envFile.readLines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) return@forEach
            val (k, v) = trimmed.split("=", limit = 2)
            result[k.trim()] = v.trim().trim('"')
        }
    }
    val localFile = rootProject.file("local.properties")
    if (localFile.exists()) {
        val props = Properties().apply { localFile.inputStream().use { load(it) } }
        props.forEach { (k, v) -> result[k.toString()] = v.toString() }
    }
    return result
}

val secrets = loadSecrets()
val supabaseUrl = secrets["SUPABASE_URL"] ?: secrets["VITE_SUPABASE_URL"] ?: "https://placeholder.supabase.co"
val supabaseKey = secrets["SUPABASE_ANON_KEY"] ?: secrets["VITE_SUPABASE_ANON_KEY"] ?: "placeholder"

android {
    testOptions { unitTests.isReturnDefaultValues = true }
    namespace = "com.app.leitor"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.app.leitor"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.3.0"

        // Só ABIs de celular (MuPDF/DjVu trazem libs nativas grandes).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }

        val driveKey = secrets["GDRIVE_API_KEY"] ?: secrets["VITE_GDRIVE_API_KEY"] ?: ""
        buildConfigField("String", "GDRIVE_API_KEY", "\"$driveKey\"")
        val groqKey = secrets["GROQ_API_KEY"] ?: secrets["VITE_GROQ_API_KEY"] ?: ""
        buildConfigField("String", "GROQ_API_KEY", "\"$groqKey\"")
        // Opcional: chave com a Books API ativada (sem ela, a cota anônima do Google Books estoura fácil).
        val booksKey = secrets["GOOGLE_BOOKS_API_KEY"] ?: secrets["VITE_GOOGLE_BOOKS_API_KEY"] ?: ""
        buildConfigField("String", "GOOGLE_BOOKS_API_KEY", "\"$booksKey\"")
        buildConfigField("String", "SUPABASE_URL", "\"${supabaseUrl.ifBlank { "https://placeholder.supabase.co" }}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${supabaseKey.ifBlank { "placeholder" }}\"")
    }

    // Assinatura de release: lê keystore.properties (fora do versionamento). Sem ele, cai na chave de debug
    // para ainda gerar um APK instalável.
    val keystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,LICENSE*,NOTICE*}"
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.ktor.client.okhttp)

    implementation(libs.okhttp)
    // ZipFile sobre SeekableByteChannel: lê CBZ direto das partições criptografadas, sem arquivo em claro.
    implementation(libs.commons.compress)
    testImplementation("junit:junit:4.13.2")
    // Livros e outros formatos: MuPDF (PDF, EPUB, MOBI/AZW3, FB2), junrar (CBR) e DjVuLibre (DJVU).
    implementation(libs.mupdf.fitz)
    implementation(libs.junrar)
    implementation(libs.djvulibre)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
}
