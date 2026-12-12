plugins { alias(libs.plugins.android.application) }

android {
    namespace = "dev.ai.elements.samples.scheduleronly"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 26; targetSdk = 36 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("io.github.junelegency:ai-elements-scheduler-bom:${providers.gradleProperty("libraryVersion").get()}"))
    implementation("io.github.junelegency.harness:harness-scheduler")
}
