plugins { alias(libs.plugins.android.application); alias(libs.plugins.kotlin.compose) }
android {
    namespace = "dev.ai.elements.samples.personalagent"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { applicationId = "dev.ai.elements.samples.personalagent"; minSdk = 26; targetSdk = 36; versionCode = 1; versionName = "consumer" }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    sourceSets.getByName("main") { kotlin.srcDir("../../personal-agent/src/main/kotlin"); manifest.srcFile("../../personal-agent/src/main/AndroidManifest.xml") }
}
dependencies {
    testImplementation(libs.junit)
    implementation(platform("io.github.junelegency:ai-elements-bom:${providers.gradleProperty("libraryVersion").get()}"))
    implementation("io.github.junelegency:ai-elements-ui")
    implementation("io.github.junelegency.harness:harness-runtime")
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
}
