plugins { alias(libs.plugins.android.application) }

android {
    namespace = "dev.ai.elements.samples.backgroundwork"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("io.github.junelegency:ai-elements-scheduler-bom:${providers.gradleProperty("libraryVersion").get()}"))
    implementation("io.github.junelegency:ai-elements-scheduler")
    androidTestImplementation(libs.junit.ext)
    androidTestImplementation(libs.androidx.test.runner)
}
