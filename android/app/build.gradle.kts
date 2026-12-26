import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun properties(name: String) = Properties().apply {
    rootProject.file(name).takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// Release signing comes from the environment (CI) or keystore.properties (local).
val keystore = properties("keystore.properties")
fun signing(env: String, prop: String): String? = System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystore.getProperty(prop)

val version = System.getenv("APP_VERSION_NAME")?.takeIf { it.isNotBlank() }?.removePrefix("v")
    ?: properties("version.properties").getProperty("VERSION_NAME", "0.0.0")

android {
    namespace = "io.github.kanareklife.car"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.kanareklife.car"
        minSdk = 29
        targetSdk = 36
        versionName = version
        versionCode = Regex("""^(\d+)\.(\d+)\.(\d+)""").find(version)!!.destructured
            .let { (x, y, z) -> x.toInt() * 10000 + y.toInt() * 100 + z.toInt() }.coerceAtLeast(1)
    }
    signingConfigs {
        create("release") {
            signing("ANDROID_KEYSTORE_FILE", "storeFile")?.let {
                storeFile = file(it)
                storePassword = signing("ANDROID_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signing("ANDROID_KEY_ALIAS", "keyAlias")
                keyPassword = signing("ANDROID_KEY_PASSWORD", "keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "Car (debug)")
            // Empty: never updates itself. -Pupdates=http://…/update.json tries updating.
            buildConfigField("String", "UPDATES", "\"${findProperty("updates") ?: ""}\"")
            // The computer, seen from the emulator; -Pserver=http://localhost:8088 for a phone with `adb reverse`.
            buildConfigField("String", "SERVER", "\"${findProperty("server") ?: "http://10.0.2.2:8088"}\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            resValue("string", "app_name", "Car")
            buildConfigField("String", "SERVER", "\"\"")
            buildConfigField("String", "UPDATES", "\"https://github.com/KanarekLife/car/releases/latest/download/update.json\"")
            signingConfigs.getByName("release").takeIf { it.storeFile != null }?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    lint {
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll("androidx.compose.material3.ExperimentalMaterial3Api", "androidx.compose.foundation.layout.ExperimentalLayoutApi")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.work)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.okhttp.mockwebserver)
}
