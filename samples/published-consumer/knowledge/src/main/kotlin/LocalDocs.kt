package dev.ai.elements.samples.knowledge

import dev.ai.elements.harness.knowledge.KnowledgeDocument
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.knowledge.LocalKnowledge

fun localDocs() = KnowledgeSearch(LocalKnowledge(listOf(KnowledgeDocument("Guide", "How to delegate a task"))))
