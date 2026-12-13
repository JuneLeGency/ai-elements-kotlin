# Knowledge search

Add `io.github.junelegency.harness:harness-knowledge` with the 0.6.0 BOM for API 26+. This artifact adds no browser, HTML parser, vector database, task runtime or Android permissions. `LocalKnowledge` indexes an app-selected list of `KnowledgeDocument` values. It ranks matching paragraphs using lexical terms and the exact phrase. It is intended for small collections. For larger datasets inject a `KnowledgeProvider` scoped to one authorized user or project.

Call `search(query, limit)` directly or attach `KnowledgeSearch` to a tool-capable agent to expose `search_knowledge(query)`. The model receives the excerpt even for local matches. Supply an approver for private corpora. A document with no publishable URL still yields text but no link. The Demo limits the index to four public guides bundled in its APK.
