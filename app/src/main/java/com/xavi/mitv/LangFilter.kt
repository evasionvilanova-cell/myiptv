package com.xavi.mitv

/**
 * Filtra/ordena categorías por idioma según el prefijo del proveedor ("ES - Acción", "EN - Comedy"...).
 * Las categorías sin prefijo se muestran siempre.
 */
object LangFilter {
    const val ALL = "ALL"
    val OPTIONS = listOf("ES", "EN", "FR", ALL)

    private val prefixRe = Regex("^\\s*([A-Za-z]{2,3})\\s*[-|:]")

    fun prefixOf(name: String): String? = prefixRe.find(name)?.groupValues?.get(1)?.uppercase()

    fun apply(lang: String, cats: List<Category>): List<Category> =
        if (lang == ALL) {
            // Todas, pero las de español primero
            cats.sortedBy { if (prefixOf(it.name) == "ES") 0 else 1 }
        } else {
            cats.filter { prefixOf(it.name).let { p -> p == null || p == lang } }
        }
}
