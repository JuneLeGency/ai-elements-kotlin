plugins {
    `java-platform`
    alias(libs.plugins.vanniktech.publish)
}

// One version for every artifact: `implementation(platform("io.github.junelegency:ai-elements-bom:<v>"))`.
dependencies {
    constraints {
        listOf(
            ":ai-elements-scheduler",
            ":ai-elements-chat", ":ai-elements-core", ":ai-elements-ui", ":ai-elements-genui", ":ai-elements-genui-google", ":ai-elements-mcp-apps", ":ai-elements-notifications", ":ai-elements-a2a", ":ai-elements-acp", ":ai-elements-koog", ":ai-elements-mermaid-native",
            ":harness:harness-core", ":harness:harness-runtime", ":harness:harness-filesystem", ":harness:harness-memory",
            ":harness:harness-planning", ":harness:harness-shell", ":harness:harness-sandbox-proot", ":harness:harness-web-fetch", ":harness:harness-knowledge", ":harness:harness-web-search", ":harness:harness-browser", ":harness:harness-device", ":harness:harness-speech", ":harness:harness-scheduler",
            ":harness:harness-scheduler-runtime",
        ).forEach { api(project(it)) }
    }
}

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
}
