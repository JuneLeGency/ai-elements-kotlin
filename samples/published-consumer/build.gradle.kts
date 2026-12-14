plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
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
        "web-fetch" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-web-fetch")
        "inspection" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-runtime")
        "documents" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core")
        "sites" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-runtime", "harness-scheduler", "harness-scheduler-runtime")
        "identity" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core")
        "memory" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-memory")
        "knowledge" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-knowledge")
        "web-search" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-web-search")
        "background-work" -> setOf("ai-elements-scheduler")
        "scheduler-only" -> setOf("ai-elements-chat", "ai-elements-core", "harness-core", "harness-scheduler")
        "personal-agent" -> setOf("ai-elements-chat", "ai-elements-ui", "ai-elements-core", "harness-core", "harness-runtime")
        else -> emptySet()
    }
    if (expected.isEmpty()) return@subprojects
    pluginManager.withPlugin("com.android.application") {
        val android = extensions.getByType<com.android.build.api.variant.ApplicationAndroidComponentsExtension>()
        val verify = tasks.register("checkLayers")
        allLayers.configure { dependsOn(verify) }
        val requested = providers.gradleProperty("libraryVersion")
        android.onVariants { variant ->
            val buildName = variant.name
            for ((scope, configuration) in mapOf("compile" to variant.compileConfiguration, "runtime" to variant.runtimeConfiguration)) {
                val artifacts = configuration.incoming.artifacts.resolvedArtifacts.map { resolved ->
                    resolved.mapNotNull { artifact ->
                        val id = artifact.id.componentIdentifier as? org.gradle.api.artifacts.component.ModuleComponentIdentifier
                        when (id?.group) {
                            "io.github.junelegency", "io.github.junelegency.harness" -> "${id.group}:${id.module}:${id.version}"
                            "org.jsoup" -> if (id.module == "jsoup") "jsoup" else null
                            else -> null
                        }
                    }.distinct().sorted()
                }
                val label = "$consumerName/$buildName/$scope"
                verify.configure {
                    inputs.property("$buildName-$scope", artifacts)
                    doLast {
                        val actual = artifacts.get().toSet()
                        val wanted = expected.mapTo(mutableSetOf()) { module ->
                            val group = if (module.startsWith("harness-")) "io.github.junelegency.harness" else "io.github.junelegency"
                            "$group:$module:${requested.get()}"
                        }
                        // Only the page reader brings jsoup and it is an implementation detail.
                        if (consumerName == "web-fetch" && scope == "runtime") wanted.add("jsoup")
                        check(actual == wanted) { "$label expected $wanted, got $actual" }
                        logger.lifecycle("$label resolved $actual")
                    }
                }
            }
        }
    }
}
