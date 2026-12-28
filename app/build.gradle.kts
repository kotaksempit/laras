import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// major.minor.patch: what the release workflow gives (-PlarasVersion=…), else that of the last release here, by its tag.
val lastRelease = runCatching {
    providers.exec { commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*.[0-9]*.[0-9]*") }.standardOutput.asText.get().trim().removePrefix("v")
}.getOrNull()
val version = providers.gradleProperty("larasVersion").orNull ?: lastRelease ?: "0.1.0"
require(Regex("""\d{1,3}\.\d{1,3}\.\d{1,3}""").matches(version)) { "the version must be major.minor.patch, not '$version'" }

// The key of the release is not in the repository: `local.properties`, which git ignores, says where it is, and on GitHub
// the environment. Without it the release is built unsigned.
val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load) }
fun secret(name: String, variable: String): String? = (System.getenv(variable) ?: local.getProperty(name))?.ifBlank { null }
val releaseKey = secret("release.storeFile", "ANDROID_KEYSTORE_FILE")

android {
    namespace = "com.kotaksempit.laras"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.kotaksempit.laras"
        minSdk = 33
        targetSdk = 37
        versionCode = version.split(".").fold(0) { code, part -> code * 1000 + part.toInt() }
        versionName = version
    }

    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey)
            storePassword = secret("release.password", "ANDROID_KEYSTORE_PASSWORD")
            keyAlias = secret("release.keyAlias", "ANDROID_KEY_ALIAS")
            keyPassword = storePassword // the same in a key made by keytool
        }
    }

    buildTypes {
        // Sits beside the release on one phone: its own id, its own name.
        debug {
            applicationIdSuffix = ".dev"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.datastore.preferences)
    implementation(libs.health.connect)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
