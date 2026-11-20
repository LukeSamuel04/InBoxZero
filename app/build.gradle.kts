import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.google.devtools.ksp")
}

val localProps = Properties().apply {
    val propFile = rootProject.file("local.properties")
    if (propFile.exists()) {
        propFile.inputStream().use { load(it) }
    }
}

fun String.escapeForBuildConfig(): String =
    "\"" + this.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val aiBaseUrl = localProps.getProperty("AI_BASE_URL", "http://127.0.0.1:11434/v1").trim()
val aiApiKey = localProps.getProperty("AI_API_KEY", "ollama").trim()
val aiDefaultModel = localProps.getProperty("AI_DEFAULT_MODEL", "qwen3.6:35b-a3b").trim()
val aiModelCandidates = localProps.getProperty("AI_MODEL_CANDIDATES", "qwen3.6:35b-a3b,llama3.1:latest,qwen3.5:2b").trim()

android {
    namespace = "com.example.inboxzero"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.inboxzero"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "AI_BASE_URL", aiBaseUrl.escapeForBuildConfig())
        buildConfigField("String", "AI_API_KEY", aiApiKey.escapeForBuildConfig())
        buildConfigField("String", "AI_DEFAULT_MODEL", aiDefaultModel.escapeForBuildConfig())
        buildConfigField("String", "AI_MODEL_CANDIDATES", aiModelCandidates.escapeForBuildConfig())
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    val room_version = "2.8.4"
    implementation("androidx.room:room-runtime:$room_version")
    implementation("androidx.room:room-ktx:$room_version")
    ksp("androidx.room:room-compiler:$room_version")
    implementation("androidx.compose.material:material-icons-extended:1.6.0")
}
