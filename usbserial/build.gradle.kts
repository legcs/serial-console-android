plugins { id("com.android.library") }

android {
    namespace = "com.hoho.android.usbserial"
    compileSdk = 34
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = false }
    buildFeatures { buildConfig = true }
}

dependencies {
    implementation("androidx.annotation:annotation:1.3.0")

}

