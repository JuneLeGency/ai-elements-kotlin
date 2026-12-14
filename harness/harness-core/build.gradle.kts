plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.vanniktech.publish)
}

// First artifact of the in-app harness group (io.github.junelegency.harness): composes a model
// and capabilities into a ChatBackend. Capability artifacts (filesystem, shell, memory…) build on it.
android {
    namespace = "dev.ai.elements.harness"

    defaultConfig {
        minSdk = 24
    }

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
    api(project(":ai-elements-core"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
}
