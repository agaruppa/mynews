package com.jocmp.capy.translation

/**
 * Why a cached segment holds the text it holds. A pass reads this before it spends anything on the
 * segment, so a block that needs no translation — or that the engine cannot translate — costs
 * neither a language detection nor a request on the next pass.
 *
 * - [OK]: a translation. The old cache, written before this column existed, is all [OK].
 * - [SAME_LANGUAGE]: the block is already in the target language. The row's text is the block
 *   itself, and the reader shows it as it is.
 * - [UNSUPPORTED]: this engine has no way to translate the block. It is not sent to that engine
 *   again.
 */
enum class TranslationSegmentStatus {
    OK,
    SAME_LANGUAGE,
    UNSUPPORTED;

    /** The value this status is stored as. */
    val storedValue: String
        get() = name

    companion object {
        /**
         * A stored value read back. A value this build does not know — a cache written by a newer
         * one — reads as [OK]: the safe reading is "this is a translation", never "skip the block".
         */
        fun fromDatabase(value: String?): TranslationSegmentStatus =
            entries.firstOrNull { it.storedValue == value } ?: OK
    }
}
