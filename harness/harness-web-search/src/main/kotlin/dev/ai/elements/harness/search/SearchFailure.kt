package dev.ai.elements.harness.search

import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** Stable categories. Display text is deliberately independent of server and transport messages. */
enum class SearchError(internal val summary: String, internal val temporary: Boolean?) {
    AUTHENTICATION("Search authentication failed.", false),
    PERMISSION_DENIED("Search access denied.", false),
    QUOTA_EXHAUSTED("Search quota exhausted.", false),
    RATE_LIMITED("Search rate limited. Try later.", true),
    TIMEOUT("Search timed out.", true),
    NETWORK("Search connection failed.", true),
    INVALID_REQUEST("Invalid search request.", false),
    INVALID_RESPONSE("Invalid search response.", null),
    RESPONSE_TOO_LARGE("Search response too large.", false),
    UPSTREAM("Search service unavailable.", true),
    UNSUPPORTED("Search option unsupported.", false),
    UNKNOWN("Search failed. Check provider settings.", null),
}

/**
 * Sanitized failure from a built-in provider. [httpStatus] is the actual HTTP status, even
 * for a business error in a 200 response. [retryable] indicates a potentially transient
 * condition, never permission to replay a query. Null means unknown.
 */
class SearchFailure internal constructor(
    val kind: SearchError,
    val providerId: String?,
    val httpStatus: Int? = null,
    val retryAfter: Duration? = null,
) : IOException(kind.summary) {
    val retryable: Boolean? get() = kind.temporary
}

// Bocha Web Search bills by balance (https://docs.bocha.cn/api/web-search).
// Tavily Search documents separate plan, PayGo and capacity limits in its OpenAPI responses.
internal fun classify(provider: String, code: Int): SearchError = when {
    provider == "bocha" && code == 403 -> SearchError.QUOTA_EXHAUSTED
    provider == "tavily" && code in 432..433 -> SearchError.QUOTA_EXHAUSTED
    provider == "tavily" && code == 434 -> SearchError.UPSTREAM
    code == 401 -> SearchError.AUTHENTICATION
    code == 402 -> SearchError.QUOTA_EXHAUSTED
    code == 403 -> SearchError.PERMISSION_DENIED
    code == 429 -> SearchError.RATE_LIMITED
    code == 408 || code == 504 -> SearchError.TIMEOUT
    code == 501 -> SearchError.UNSUPPORTED
    code in 500..599 -> SearchError.UPSTREAM
    code in setOf(400, 404, 405, 413, 414, 415, 422) -> SearchError.INVALID_REQUEST
    else -> SearchError.UNKNOWN
}

/** [RFC 9110 §10.2.3](https://www.rfc-editor.org/rfc/rfc9110.html#section-10.2.3). Ignore unusable delays rather than treating them as immediate retries. */
internal fun retryDelay(header: String?, now: Instant): Duration? {
    val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (value.all { it in '0'..'9' }) {
        return value.toLongOrNull()?.takeIf { it <= Long.MAX_VALUE / 1000 }?.let(Duration::ofSeconds)
    }
    return try {
        val date = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        Duration.between(now, date).coerceAtLeast(Duration.ZERO)
    } catch (_: DateTimeParseException) {
        null
    }
}
