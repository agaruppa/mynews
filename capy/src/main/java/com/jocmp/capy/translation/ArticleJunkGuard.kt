package com.jocmp.capy.translation

/**
 * 0.5.42: the fuse on the blocks a chat model is allowed to leave out of an article.
 *
 * The model is told, in the same request that translates the article, to answer `h: ""` for a block
 * that is not part of the article — an advert, a "subscribe to our channel" box, "read also", a
 * cookie banner, a donation appeal, an author bio. A model told that can also get carried away and
 * empty half the article. The fuse is what keeps that from reaching the reader:
 *
 * - the headline ([HtmlSegments.TITLE_INDEX]) is never left out, and neither are the first
 *   [PROTECTED_LEADING_BLOCKS] blocks of the body — the opening of the article is not an advert;
 * - no pass leaves out more than [MAX_DROPPED_PERCENT] per cent of the blocks of the body, and the
 *   whole set is refused when the model names more than that: a model that marks more than a third
 *   of an article as junk is not picking adverts any more, it is emptying the text, and then the
 *   article stays whole in its own words instead of losing its substance.
 *
 * The fuse works on what it is given, so the same rule holds for the candidates of one batch as
 * for the candidates of the whole article: the answer can only ever shrink the set, never enlarge
 * it. It is a pure function, which is what makes it testable.
 */
internal object ArticleJunkGuard {
    /** The share of an article's body blocks that may be left out by one pass. */
    const val MAX_DROPPED_PERCENT = 40

    /** The opening blocks of the body: the first paragraphs are never junk. */
    const val PROTECTED_LEADING_BLOCKS = 2

    /**
     * The candidates of [candidates] (indices the model answered with an empty `h`) that really
     * may be left out of an article whose body blocks are [bodyIndices], in article order. An
     * index outside the body, the headline, one of the first [PROTECTED_LEADING_BLOCKS] blocks and
     * — when the model named more than the cap — every candidate at all are refused.
     */
    fun drops(candidates: Set<Int>, bodyIndices: List<Int>): Set<Int> {
        val body = bodyIndices.filter { it != HtmlSegments.TITLE_INDEX }

        if (body.isEmpty()) return emptySet()

        val protected = body.take(PROTECTED_LEADING_BLOCKS).toSet()

        val droppable = candidates.filter { it in body && it !in protected }.toSet()

        if (droppable.isEmpty()) return emptySet()

        val cap = body.size * MAX_DROPPED_PERCENT / 100

        return if (droppable.size > cap) emptySet() else droppable
    }
}
