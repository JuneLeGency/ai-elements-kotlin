plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.ai.elements.samples.inspection"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "dev.ai.elements.samples.inspection"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = providers.gradleProperty("libraryVersion").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (providers.gradleProperty("inspectionCandidate").orNull == "true") {
        sourceSets.getByName("test") { kotlin.srcDir("src/candidateTest/kotlin") }
    }
    testOptions.unitTests.all { it.systemProperty("inspection.skills", file("src/main/assets/skills").absolutePath) }
}

dependencies {
    implementation(platform("io.github.junelegency:ai-elements-bom:${providers.gradleProperty("libraryVersion").get()}"))
    implementation("io.github.junelegency.harness:harness-runtime")
    implementation(libs.activity.compose)
    implementation(libs.compose.material3)
    testImplementation(libs.junit)
    androidTestImplementation(libs.junit.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.compose.ui.test.junit4)
}
