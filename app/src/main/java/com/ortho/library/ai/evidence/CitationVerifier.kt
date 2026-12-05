package com.ortho.library.ai.evidence

/** Enforces the closed citation set: no invented E# and no page outside the pack. */
object CitationVerifier {
    private val TAG = Regex("""\[E(\d+)\]""")

    /** Removes any citation tag that is not present in the pack. */
    fun dropUnknownCitations(text: String, pack: EvidencePack): String {
        val valid = pack.items.map { it.label }.toSet()
        return TAG.replace(text) { match ->
            if ("E${match.groupValues[1]}" in valid) match.value else ""
        }
    }

    fun citedItems(text: String, pack: EvidencePack): List<EvidenceItem> {
        val tags = TAG.findAll(text).map { "E${it.groupValues[1]}" }.toSet()
        return pack.items.filter { it.label in tags }
    }

    /** A quote is valid only when it appears verbatim in the evidence it claims. */
    fun quoteIsVerbatim(label: String, quote: String, pack: EvidencePack): Boolean =
        pack.items.firstOrNull { it.label == label }?.quote?.contains(quote) == true

    /** Page numbers are read from the pack only; generated page strings are never trusted. */
    fun pageNumbers(citations: List<EvidenceItem>): List<Int> = citations.map { it.pageNo }
}
