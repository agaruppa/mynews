package com.jocmp.capy.cleanup

import com.jocmp.capy.common.stripTitleMarkup
import java.text.Normalizer
import java.util.Locale

/**
 * Produces the comparison key used to detect the same headline published twice.
 *
 * The key is deliberately blunt: markup is stripped, the text is NFKC-normalised, lower-cased
 * and reduced to letters and digits only. Two titles with the same letters in the same order are
 * treated as the same story, which is exactly the wanted rule here; no word similarity is scored.
 */
object TitleNormalizer {
    fun normalize(raw: String): String {
        return raw
            .stripTitleMarkup()
            .let { Normalizer.normalize(it, Normalizer.Form.NFKC) }
            .lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }
            .trim()
    }
}
