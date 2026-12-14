plugins { alias(libs.plugins.android.application) }

android {
    namespace = "dev.ai.elements.samples.documents"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 24; targetSdk = 36 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation(libs.junit)
    implementation(platform("io.github.junelegency:ai-elements-bom:${providers.gradleProperty("libraryVersion").get()}"))
    implementation("io.github.junelegency.harness:harness-core")
}
