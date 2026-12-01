plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
}
android { namespace = "org.broken"; compileSdk = 34
  defaultConfig { applicationId = "org.broken"; minSdk = 21; targetSdk = 34 }
}
