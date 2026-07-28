import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.ksp)
}

android {
  namespace = "dev.jellyfinwear"
  compileSdk = 37

  defaultConfig {
    applicationId = "dev.jellyfinwear"
    // Pixel Watch 4 (Wear OS 6 / API 37) is the target. minSdk 33 keeps Wear OS 4+
    // emulator images usable.
    minSdk = 33
    targetSdk = 36
    versionCode = 1
    versionName = "0.1"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  buildTypes {
    release {
      // Left off deliberately. The bulk of the release speed-up comes from `debuggable
      // false` and the Compose compiler's release mode, not from R8 shrinking; turning
      // minification on would put kotlinx.serialization's generated serializers (the
      // Jellyfin SDK's whole model layer), Room's generated DAOs and Media3's reflective
      // extractor lookup at risk of being stripped, and none of those failures show up at
      // build time. Enable it only alongside a real on-device pass over browse, playback
      // and downloads.
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")

      // Signed with the debug key on purpose: this app is sideloaded onto one watch, and
      // sharing the key with the debug build makes release an in-place upgrade that keeps
      // the session, library database and downloaded files. A distinct release key would
      // force an uninstall and wipe all three. Swap in a real keystore before this is ever
      // distributed.
      signingConfig = signingConfigs.getByName("debug")
    }
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  compileOptions {
    sourceCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
    targetCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
  }
}

kotlin {
  compilerOptions {
    jvmTarget = JvmTarget.fromTarget(libs.versions.kotlinJvmTarget.get())
  }
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.service)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.guava)
  implementation(libs.okhttp)

  implementation(libs.wear.compose.material3)
  implementation(libs.wear.compose.foundation)
  implementation(libs.wear.compose.navigation)
  implementation(libs.wear.ongoing)
  implementation(libs.wear.input)
  implementation(libs.compose.ui.tooling.preview)
  implementation(libs.wear.tooling.preview)
  debugImplementation(libs.compose.ui.tooling)

  implementation(libs.media3.exoplayer)
  implementation(libs.media3.exoplayer.hls)
  implementation(libs.media3.session)
  implementation(libs.media3.datasource.okhttp)

  implementation(libs.room.runtime)
  implementation(libs.room.ktx)
  ksp(libs.room.compiler)

  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)
  implementation(libs.jellyfin.core)
  implementation(libs.slf4j.api)
  runtimeOnly(libs.slf4j.android)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  androidTestImplementation(libs.junit)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.kotlinx.coroutines.test)
}
