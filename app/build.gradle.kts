plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

android {
  namespace = "com.defense.signalsentry"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.defense.signalsentry"
    minSdk = 26
    targetSdk = 35
    versionCode = 9
    versionName = "0.3.4"
  }

  // Bench debug key, pinned to a keystore that lives in the workspace.
  // Why: the default debug keystore sits in the build machine's ephemeral
  // home and regenerated between the V0.1 and V0.2 builds, changing the
  // signing cert. Pinning this key means every future SignalSentry build
  // installs as an update over the last, and the on-phone baseline/history
  // survive updates. See release-prep/RELEASE-PREP.md.
  signingConfigs {
    create("benchDebug") {
      storeFile = file("signing/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    debug {
      signingConfig = signingConfigs.getByName("benchDebug")
    }
    release {
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  debugImplementation(libs.androidx.compose.ui.tooling)
}
