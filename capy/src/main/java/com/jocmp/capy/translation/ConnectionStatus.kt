package com.jocmp.capy.translation

/**
 * Result of a provider round-trip. Deliberately free of provider text: the UI maps the kind to a
 * localized string, so a stray API message (which can echo the key) never reaches the screen.
 */
sealed class ConnectionStatus {
    data object Working : ConnectionStatus()

    data class Failure(
        val kind: LlmErrorKind,
        val code: Int = 0,
    ) : ConnectionStatus()
}

enum class LlmErrorKind {
    UNAUTHORIZED,
    MODEL_NOT_FOUND,
    UNREACHABLE,
    PROVIDER_LIMIT,
    SERVER_ERROR,
    LENGTH,
}

class LlmException(
    val kind: LlmErrorKind,
    val code: Int = 0,
    cause: Throwable? = null,
) : Exception(kind.name, cause)
