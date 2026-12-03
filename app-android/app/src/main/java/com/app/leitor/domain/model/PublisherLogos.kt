package com.app.leitor.domain.model

import java.text.Normalizer

/**
 * Logos das principais editoras (mesmo mapa do app Web, `src/data/publisherLogos.ts`).
 * As imagens ficam em `assets/publishers/`. Dark Horse só existe em SVG: fica com o monograma.
 */
object PublisherLogos {
    private class Rule(val asset: String, val patterns: List<String>)

    // Ordem importa no casamento parcial: "DC Black Label" antes de "DC Comics".
    private val RULES = listOf(
        Rule("marvel.webp", listOf("marvel", "marvel comics", "marvel entertainment", "marvel worldwide", "marvel studios", "marvel knights", "marvel max", "ultimate marvel")),
        Rule("dc-black-label.png", listOf("dc black label", "black label")),
        Rule("dc-comics.png", listOf("dc comics", "dc", "detective comics", "dc entertainment")),
        Rule("image-comics.png", listOf("image comics", "image")),
        Rule("idw-publishing.webp", listOf("idw", "idw publishing", "idw comics")),
        Rule("shonen-jump.webp", listOf("shonen jump", "weekly shonen jump", "jump", "shueisha")),
        Rule("archie-comics.webp", listOf("archie", "archie comics")),
        Rule("boom-studios.png", listOf("boom", "boom!", "boom studios", "boom! studios")),
        Rule("dynamite-entertainment.png", listOf("dynamite", "dynamite entertainment")),
        Rule("pipoca-e-nanquim.png", listOf("pipoca & nanquim", "pipoca e nanquim", "pipoca nanquim")),
    )

    internal fun normalize(input: String): String =
        Normalizer.normalize(input, Normalizer.Form.NFD).replace(Regex("""\p{M}+"""), "")
            .lowercase()
            .replace(Regex("[_-]+"), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    /** Nome do arquivo em `assets/publishers/`, ou null (usa o monograma). */
    fun assetFor(publisher: String?): String? {
        if (publisher.isNullOrBlank()) return null
        val n = normalize(publisher)
        if (n.isEmpty()) return null
        RULES.firstOrNull { n in it.patterns }?.let { return it.asset }
        // Parcial: padrões curtos ("dc") só como palavra inteira, para não casar "dc" dentro de outra palavra.
        return RULES.firstOrNull { r ->
            r.patterns.any { p ->
                if (p.length <= 2) Regex("""(^|\s)""" + Regex.escape(p) + """(\s|$)""").containsMatchIn(n) else n.contains(p)
            }
        }?.asset
    }
}
