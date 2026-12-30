import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

val localProps = Properties().apply {
  val localFile = rootProject.file("local.properties")
  if (localFile.exists()) {
    localFile.inputStream().use { load(it) }
  }
}

fun readRawConfig(name: String, defaultValue: String = ""): String {
  val fromLocal = localProps.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }
  val fromEnv = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }
  return fromLocal ?: fromEnv ?: defaultValue
}

fun readConfig(name: String, defaultValue: String = ""): String {
  return readRawConfig(name, defaultValue).replace("\"", "\\\"")
}

val appVersionName = readConfig("APP_VERSION_NAME", "1.2.89")
val appVersionCode = readConfig("APP_VERSION_CODE", "106").toIntOrNull() ?: 106

android {
  namespace = "com.scanai.app"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.scanai.app"
    minSdk = 26
    targetSdk = 36
    versionCode = appVersionCode
    versionName = appVersionName

    buildConfigField("String", "GEMINI_API_KEY", "\"${readConfig("GEMINI_API_KEY")}\"")
    buildConfigField(
      "String",
      "GEMINI_PROXY_URL",
      "\"${readConfig("GEMINI_PROXY_URL", "https://scanai-gemini-proxy.mr-quynh91.workers.dev")}\"",
    )
    buildConfigField("String", "GEMINI_PROXY_TOKEN", "\"${readConfig("GEMINI_PROXY_TOKEN")}\"")
    buildConfigField(
      "String",
      "PRIVACY_POLICY_URL",
      "\"${readConfig("PRIVACY_POLICY_URL", "https://github.com/mrquynh91-cyber/scanai-pro/blob/main/PRIVACY_POLICY.md")}\"",
    )
  }

  flavorDimensions += "distribution"
  productFlavors {
    create("direct") {
      dimension = "distribution"
      buildConfigField("boolean", "IS_PLAY_STORE_BUILD", "false")
      buildConfigField(
        "String",
        "GITHUB_OTA_REPO",
        "\"${readConfig("GITHUB_OTA_REPO", "mrquynh91-cyber/scanai-pro")}\"",
      )
      buildConfigField("String", "GITHUB_OTA_TOKEN", "\"${readConfig("GITHUB_OTA_TOKEN")}\"")
    }
    create("play") {
      dimension = "distribution"
      applicationId = readConfig("PLAY_APPLICATION_ID", "vn.quynh.scanaipro")
      buildConfigField("boolean", "IS_PLAY_STORE_BUILD", "true")
      buildConfigField("String", "GITHUB_OTA_REPO", "\"\"")
      buildConfigField("String", "GITHUB_OTA_TOKEN", "\"\"")
    }
  }

  signingConfigs {
    create("release") {
      val storePath = readRawConfig("RELEASE_STORE_FILE")
      if (storePath.isNotEmpty()) {
        storeFile = file(storePath)
        storePassword = readRawConfig("RELEASE_STORE_PASSWORD")
        keyAlias = readRawConfig("RELEASE_KEY_ALIAS")
        keyPassword = readRawConfig("RELEASE_KEY_PASSWORD")
      }
    }
  }

  buildTypes {
    release {
      val releaseSigning = signingConfigs.getByName("release")
      if (releaseSigning.storeFile != null) {
        signingConfig = releaseSigning
      }
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // UI Icons & Images
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.coil.compose)

  // ML Kit Document Scanner + On-Device Text Recognition (Offline Smart PDF Editor)
  implementation(libs.mlkit.document.scanner)
  implementation(libs.mlkit.text.recognition)

  // CameraX for seamless in-app continuous multi-page scanner (manual & auto-capture)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)

  // On-Device Deep Learning Document 4-Corner Detector (DocAligner PP-LCNet100 ONNX, 16KB aligned)
  implementation(libs.onnxruntime.android)

  // Networking & Serialization for Encrypted Gemini Backend
  implementation(libs.okhttp)
  implementation(libs.kotlinx.serialization.json)
}
