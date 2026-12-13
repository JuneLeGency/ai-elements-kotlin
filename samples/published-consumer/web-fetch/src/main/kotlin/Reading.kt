package dev.ai.elements.samples.webfetch

import dev.ai.elements.harness.fetch.WebFetch

fun approvedPages() = WebFetch(setOf("kotlinlang.org"), maxChars = 3000)
suspend fun readIntro() = approvedPages().fetch("https://kotlinlang.org/docs/home.html")
