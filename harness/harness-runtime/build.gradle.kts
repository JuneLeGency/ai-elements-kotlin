plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.vanniktech.publish)
}

android {
    namespace = "dev.ai.elements.harness.runtime"
    defaultConfig { minSdk = 24 }
    testOptions.unitTests.all { test ->
        (findProperty("liveOllama") as String?)?.let { test.systemProperty("live.ollama", it) }
        (findProperty("liveModel") as String?)?.let { test.systemProperty("live.model", it) }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":harness:harness-core"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
}
