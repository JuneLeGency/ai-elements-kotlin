plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

subprojects {
    // Candidate SNAPSHOTs can be republished locally; immutable third-party releases stay cached.
    configurations.configureEach { resolutionStrategy.cacheChangingModulesFor(0, "seconds") }
}

// Resolve real Maven artifacts. A BOM constraint is not a dependency edge.
val allLayers = tasks.register("checkLayers")
subprojects {
    val consumerName = name
    val expected = when (consumerName) {
        "ui-only" -> setOf("ai-elements-chat", "ai-elements-ui")
        "pure-client" -> setOf("ai-elements-chat", "ai-elements-ui", "ai-elements-core")
        "in-app-agent" -> setOf("ai-elements-chat", "ai-elements-ui", "ai-elements-core", "harness-core", "harness-filesystem", "harness-planning")
        "background-work" -> setOf("ai-elements-scheduler")
        "scheduler-only" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-scheduler")
        "personal-agent" -> setOf("ai-elements-chat", "ai-elements-ui", "ai-elements-core", "harness-core", "harness-runtime")
        else -> emptySet()
    }
    if (expected.isEmpty()) return@subprojects
    pluginManager.withPlugin("com.android.application") {
        val android = extensions.getByType<com.android.build.api.variant.ApplicationAndroidComponentsExtension>()
        android.onVariants(android.selector().withBuildType("debug")) { variant ->
            val artifacts = variant.runtimeConfiguration.incoming.artifacts.resolvedArtifacts.map { resolved ->
                resolved.mapNotNull { artifact ->
                    val module = artifact.id.componentIdentifier as? org.gradle.api.artifacts.component.ModuleComponentIdentifier
                    module?.takeIf { it.group in setOf("io.github.junelegency", "io.github.junelegency.harness") }?.module
                }.distinct().sorted()
            }
            val verify = tasks.register("checkLayers") {
                inputs.property("resolvedModules", artifacts)
                doLast {
                    val actual = artifacts.get().toSet()
                    check(actual == expected) { "$consumerName expected $expected, got $actual" }
                    logger.lifecycle("$consumerName resolved $actual")
                }
            }
            allLayers.configure { dependsOn(verify) }
        }
    }
}
