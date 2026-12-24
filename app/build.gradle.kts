import java.io.FileInputStream
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.bha.assistant"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.bha.assistant"
    minSdk = 29
    targetSdk = 36
    versionCode = 14
    versionName = "1.3.6"
  }

  signingConfigs {
    val signingProps = Properties().apply {
      val propFile = rootProject.file("signing.properties")
      if (propFile.isFile) {
        FileInputStream(propFile).use { load(it) }
      }
    }
    val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
      ?: signingProps.getProperty("keystorePath")?.takeIf { it.isNotBlank() }
    val ksPass = System.getenv("ANDROID_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
      ?: signingProps.getProperty("keystorePassword")?.takeIf { it.isNotBlank() }
    val kAlias = System.getenv("ANDROID_KEY_ALIAS")?.takeIf { it.isNotBlank() }
      ?: System.getenv("ANDROID_KEYSTORE_ALIAS")?.takeIf { it.isNotBlank() }
      ?: signingProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    val kPass = System.getenv("ANDROID_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
      ?: signingProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
    if (!ksPath.isNullOrBlank() && !ksPass.isNullOrBlank() && !kAlias.isNullOrBlank() && !kPass.isNullOrBlank()) {
      create("release") {
        val ksFileObj = file(ksPath)
        storeFile = if (ksFileObj.isFile) ksFileObj else rootProject.file(ksPath)
        storePassword = ksPass
        keyAlias = kAlias
        keyPassword = kPass
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfigs.findByName("release")?.let { signingConfig = it }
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
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_17)
  }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.service)
  implementation(libs.androidx.datastore.preferences)

  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  debugImplementation(libs.androidx.compose.ui.tooling)

  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
