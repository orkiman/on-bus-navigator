package dev.onbus.core

import java.text.Normalizer
import java.util.Locale

/** A small map catalog, not an online geocoder. Never infer an address number. */
object HebrewDestinationSearch {
    data class Point(val id: String, val label: String, val lat: Double, val lon: Double,
                     val kind: String, val address: String?, val aliases: List<String>)
    private val vowelMarks = Regex("\\p{M}+")
    private val quotes = Regex("['’‘\"׳״`]")
    private val separators = Regex("[^\\p{L}\\p{Nd}]+")
    private val digits = Regex("\\p{Nd}+")
    private fun clean(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKD)
        .lowercase(Locale.ROOT).replace(vowelMarks, "").replace(quotes, "")
        .replace(separators, " ").trim()

    private fun query(s: String): String = clean(s)
        .removePrefix("רחוב ").removePrefix("רח ").let { q ->
            if (q.length > " כפר סבא".length && q.endsWith(" כפר סבא")) q.removeSuffix(" כפר סבא") else q
        }

    fun search(input: String, points: List<Point>, max: Int = 8): List<Point> {
        require(max in 1..20)
        val q = query(input)
        if (q.length < 2 || q.none { it.isLetter() }) return emptyList()
        val qTerms = q.split(' ')
        val qNumbers = digits.findAll(q).map { it.value }.toList()
        return points.mapNotNull { p ->
            val candidates = listOfNotNull(p.label, p.address) + p.aliases
            val best = candidates.map(::clean).mapNotNull { name ->
                if (qNumbers.isNotEmpty() && digits.findAll(name).map { it.value }.toList() != qNumbers) null
                else when {
                    q == name -> 0
                    name.startsWith(q) -> 1
                    qTerms.all { it.isNotBlank() && name.split(' ').any { term -> term.startsWith(it) } } -> 2
                    else -> null
                }
            }.minOrNull()
            best?.let { Triple(it, p.label.length, p) }
        }.sortedWith(compareBy({ it.first }, { it.second }, { it.third.label }, { it.third.id }))
            .map { it.third }.take(max)
    }
}
