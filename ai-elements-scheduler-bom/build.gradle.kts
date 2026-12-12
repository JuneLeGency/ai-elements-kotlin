plugins {
    `java-platform`
    alias(libs.plugins.vanniktech.publish)
}

dependencies {
    constraints {
        api(project(":ai-elements-scheduler"))
        api(project(":harness:harness-scheduler"))
        api(project(":harness:harness-scheduler-runtime"))
    }
}

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
}
