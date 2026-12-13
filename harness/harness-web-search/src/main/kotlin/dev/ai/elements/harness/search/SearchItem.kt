package dev.ai.elements.harness.search

import dev.ai.elements.core.model.SourceDetails
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/**
 * A candidate, not necessarily cited. Times retain source precision (including a missing zone).
 * [estimatedAt] is a provider estimate that cannot distinguish publication from revision.
 * A custom provider can attach provenance via [withMetadata] at the point of retrieval.
 */
class SearchItem internal constructor(
    val title: String,
    val url: String,
    val snippet: String,
    internal val details: SourceDetails,
) {
    constructor(title: String, url: String, snippet: String) : this(title, url, snippet, SourceDetails(url))

    val providerId: String? get() = details.providerId
    val publishedAt: String? get() = details.publishedAt
    val updatedAt: String? get() = details.updatedAt
    val retrievedAt: String? get() = details.retrievedAt
    val estimatedAt: String? get() = details.estimatedAt

    /** Use an opaque public identifier, never a credential or endpoint. Invalid dates stay unknown. */
    fun withMetadata(
        providerId: String? = this.providerId,
        publishedAt: String? = this.publishedAt,
        updatedAt: String? = this.updatedAt,
        retrievedAt: String? = this.retrievedAt,
        estimatedAt: String? = this.estimatedAt,
    ): SearchItem {
        require(providerId == null || providerId.matches(PROVIDER)) { "Invalid provider identifier." }
        return SearchItem(title, url, snippet, SourceDetails(
            url, providerId, publishedAt.validDate(), updatedAt.validDate(), retrievedAt.validDate(), estimatedAt.validDate(),
        ))
    }

    internal fun trimmed() = SearchItem(
        title.ifBlank { url }.take(180).dropLastWhile { it.isHighSurrogate() },
        url, snippet.take(800).dropLastWhile { it.isHighSurrogate() }, details,
    )

    internal fun describe(): String = listOfNotNull(
        providerId?.let { "provider=$it" },
        publishedAt?.let { "published=$it" },
        updatedAt?.let { "updated=$it" },
        estimatedAt?.let { "published-or-updated estimate=$it" },
        retrievedAt?.let { "retrieved=$it" },
    ).joinToString(" · ")
}

private val PROVIDER = Regex("[a-zA-Z0-9._:-]{1,64}")

private val compactOffset = Regex("""[+-]\d{4}$""")

// Do not coerce a local date to midnight, add a time zone, or parse relative ages.
internal fun String?.validDate(): String? {
    val value = this?.trim()?.takeIf { it.length in 10..48 && it.none(Char::isISOControl) } ?: return null
    return try {
        when {
            value.length == 10 -> LocalDate.parse(value)
            value[10] == 'T' || value[10] == ' ' -> {
                val time = value.replaceRange(10, 11, "T")
                val normalized = if (compactOffset.containsMatchIn(time)) time.dropLast(2) + ":" + time.takeLast(2) else time
                DateTimeFormatter.ISO_DATE_TIME.parse(normalized)
            }
            else -> DateTimeFormatter.RFC_1123_DATE_TIME.withResolverStyle(ResolverStyle.STRICT).parse(value)
        }
        value
    } catch (_: DateTimeParseException) {
        null
    }
}
