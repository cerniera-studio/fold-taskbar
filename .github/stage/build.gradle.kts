// A stand-in app for the emulator's Cortesia test (cortesia.sh): built only there, never part of the bar.
plugins { id("com.android.application") }
android {
    namespace = "com.cerniera.stage"; compileSdk = 35
    defaultConfig { applicationId = "com.cerniera.stage"; minSdk = 31; targetSdk = 33; versionCode = 1; versionName = "1" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
