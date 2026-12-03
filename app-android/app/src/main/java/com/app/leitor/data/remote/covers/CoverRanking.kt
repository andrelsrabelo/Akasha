package com.app.leitor.data.remote.covers

/** Contexto da busca usado para pontuar as candidatas (variantes de título, autor e ISBN do arquivo). */
internal data class RankContext(
    val titleVariants: List<String>,
    val author: String?,
    val isbn: String?,
)

/**
 * Ranqueamento de capas (Plano de Correções §6.3).
 * Pontos: PT-BR +50 · ISBN igual +35 · título casa +30 · autor casa +10 · alta resolução +20 · placeholder -40.
 * Só candidatas cujo título casa entram; a escolha automática exige [MIN_SCORE]. Abaixo disso, o chamador
 * usa a capa embutida no arquivo em vez de aplicar uma capa errada.
 */
internal object CoverRanking {
    const val MIN_SCORE = 50

    private val PLACEHOLDER_MARKERS = listOf(
        "image not available", "image_not_available", "imagenotavailable", "placeholder", "no_cover", "nophoto",
    )

    fun isPtLanguage(lang: String): Boolean = lang.startsWith("pt", true) || lang.equals("por", true)

    /** Imagens que já vêm no maior tamanho que a fonte oferece (Apple 900x900, Open Library -L, Google zoom=1). */
    fun isHighRes(url: String): Boolean =
        url.contains("900x900") || url.contains("-L.jpg") || url.contains("zoom=1") || url.contains("fife=w800")

    fun isPlaceholder(c: CoverCandidate): Boolean {
        val s = (c.url + " " + c.title).lowercase()
        return PLACEHOLDER_MARKERS.any { it in s }
    }

    fun titleMatches(c: CoverCandidate, ctx: RankContext): Boolean =
        ctx.titleVariants.any { OnlineCoverSearch.matchesBook(it, c.title, ctx.author, c.author) }

    fun score(c: CoverCandidate, ctx: RankContext): Int {
        var s = 0
        if (isPtLanguage(c.language)) s += 50
        val wantedIsbn = ctx.isbn
        if (wantedIsbn != null && c.isbn != null && c.isbn == wantedIsbn) s += 35
        if (titleMatches(c, ctx)) s += 30
        val author = ctx.author
        if (author != null && c.author.isNotBlank() && OnlineCoverSearch.authorMatches(author, c.author)) s += 10
        if (isHighRes(c.url)) s += 20
        if (isPlaceholder(c)) s -= 40
        return s
    }

    /** Melhor candidata para a escolha automática; null se nenhuma passar no portão de título e no limiar. */
    fun best(list: List<CoverCandidate>, ctx: RankContext): CoverCandidate? =
        list.asSequence()
            .filter { titleMatches(it, ctx) && !isPlaceholder(it) }
            .map { it to score(it, ctx) }
            .filter { it.second >= MIN_SCORE }
            .maxByOrNull { it.second }
            ?.first
}
