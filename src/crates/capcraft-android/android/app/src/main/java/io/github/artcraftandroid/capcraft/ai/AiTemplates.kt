package io.github.artcraftandroid.capcraft.ai

import org.json.JSONObject

/** An advert to fill in: a script written beforehand, for which no service is asked. */
enum class AiTemplate(val file: String) {
    PRODUCT("product"), PROMO("promo"), OPENING("opening");

    val label get() = when (this) {
        PRODUCT -> AiText.t("Product", "Produit")
        PROMO -> AiText.t("Promotion", "Promotion")
        OPENING -> AiText.t("Shop opening", "Ouverture de boutique")
    }
}

/** The user's words for it; what is left empty is not shown. */
data class AiTemplateWords(val name: String = "", val line: String = "", val price: String = "", val old: String = "", val contact: String = "")

/** How long one lasts, seconds. */
const val TEMPLATE_SECONDS = 10.0

/** The script of a template, [code], with those words in it. */
fun templateScript(code: String, words: AiTemplateWords, french: Boolean): String {
    fun short(s: String) = s.trim().take(120)
    val data = JSONObject().put("name", short(words.name)).put("line", short(words.line)).put("price", short(words.price))
        .put("old", short(words.old)).put("contact", short(words.contact))
        .put("words", JSONObject().put("opening", if (french) "Grande ouverture" else "Grand opening"))
    return "const DATA = $data;\n$code"
}
