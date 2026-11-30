plugins { id("com.android.library") }

android {
    namespace = "com.termux.view"
    compileSdk = 34
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = false }
}

dependencies {
    implementation("androidx.annotation:annotation:1.3.0")
    api(project(":terminal-emulator"))
}

