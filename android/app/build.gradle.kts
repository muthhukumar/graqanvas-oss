import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.google.services)
}

// Version is read by the Sefira publisher and bumps on APK builds. -PnoBump skips the bump.
val versionPropertiesFile = rootProject.file("version.properties")
val versionProps = Properties().apply { versionPropertiesFile.inputStream().use { load(it) } }
fun versionInt(key: String) = versionProps.getProperty(key).trim().toInt()
val isApkBuild = gradle.startParameter.taskNames.any { task ->
    task.lowercase().let { "assemble" in it || "bundle" in it || "package" in it }
}
// CI (release-apk.yml) passes VERSION_CODE / VERSION_NAME; local builds bump version.properties.
val ciVersionCode = System.getenv("VERSION_CODE")?.toIntOrNull()
val ciVersionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() }
val bump = isApkBuild && !project.hasProperty("noBump") && ciVersionCode == null
val resolvedVersionCode = ciVersionCode ?: (versionInt("versionCode") + if (bump) 1 else 0)
val resolvedPatch = versionInt("versionPatch") + if (bump) 1 else 0
val resolvedVersionName = ciVersionName ?: "${versionInt("versionMajor")}.${versionInt("versionMinor")}.$resolvedPatch"
if (bump) {
    versionProps.setProperty("versionCode", resolvedVersionCode.toString())
    versionProps.setProperty("versionPatch", resolvedPatch.toString())
    versionPropertiesFile.outputStream().use { versionProps.store(it, "APK version, bumped on APK builds") }
}

// Release signing comes from the git-ignored keystore.properties (debug signing if it's missing).
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.muthukumar.graqanvas"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.muthukumar.graqanvas"
        minSdk = 26
        targetSdk = 36
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
    }

    signingConfigs {
        create("release") {
            storeFile = keystoreProps.getProperty("storeFile")?.let { rootProject.file(it) }
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (keystoreProps.isEmpty) signingConfigs.getByName("debug") else signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}
