package se.pundaren.guide.kartlager

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import java.util.Locale

/**
 * En gatubild från Mapillary, som kartproxyn lämnar den. Licensen (CC BY-SA 4.0) kräver att
 * fotografen och licensen alltid visas tillsammans med bilden, och Mapillarys villkor kräver att
 * Mapillary anges med länk till bildens sida.
 */
data class Gatubild(
    val id: String,
    val lat: Double,
    val lon: Double,
    /** Tidpunkten i UTC, ISO 8601, som Mapillary angav den. */
    val tagen: String,
    val fotograf: String,
    val sekvens: String?,
    val kompass: Double?,
    val sida: String,
    val licens: String,
) {
    /** Upphovsraden som visas under bilden. */
    val upphov: String get() = "Foto: $fotograf, ${tagen.take(10)} · $licens · Mapillary"
}

/** Svar från gatubildstjänsten (via proxyn). */
sealed interface Textsvar {
    data class Text(val text: String) : Textsvar
    data class Fel(val skal: String) : Textsvar
}

/** Hämtar text (JSON) över https. Implementeras av :kartlager:http och av tester. */
fun interface TextHamtare {
    fun hamtaText(adress: String): Textsvar
}

class Gatubildsfel(message: String) : IllegalArgumentException(message)

/** Adresser och tolkning för Mapillary via kartproxyn. Ingen token finns här: den ligger i proxyn. */
object Gatubilder {
    const val MAPILLARY = "mapillary"
    private val json = Json { ignoreUnknownKeys = true }
    private val ID = Regex("^[0-9]{1,20}$")
    private val SEKVENS = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun naraAdress(proxy: String, lat: Double, lon: Double): String? {
        val p = Adresser.normaliseraProxy(proxy) ?: return null
        if (lat.isNaN() || lon.isNaN() || lat !in -85.0..85.0 || lon !in -180.0..180.0) return null
        return "$p/mly/nara?lat=${"%.6f".format(Locale.ROOT, lat)}&lon=${"%.6f".format(Locale.ROOT, lon)}"
    }

    fun bildAdress(proxy: String, id: String): String? =
        Adresser.normaliseraProxy(proxy)?.takeIf { ID.matches(id) }?.let { "$it/mly/bild/$id" }

    fun bildfilAdress(proxy: String, id: String): String? = bildAdress(proxy, id)?.let { "$it.jpg" }

    fun sekvensAdress(proxy: String, sekvens: String): String? =
        Adresser.normaliseraProxy(proxy)?.takeIf { SEKVENS.matches(sekvens) }?.let { "$it/mly/sekvens/$sekvens" }

    /** Läser en bild. Kastar [Gatubildsfel] om något obligatoriskt saknas, så att upphovet aldrig gissas. */
    fun bild(text: String): Gatubild = bild(objekt(text))

    /** Svaret från /mly/nara: närmaste bild, eller null om det inte finns någon i närheten. */
    fun nara(text: String): Gatubild? = when (val b = objekt(text)["bild"]) {
        null, is JsonNull -> null
        is JsonObject -> bild(b)
        else -> throw Gatubildsfel("bild har fel form")
    }

    /** Svaret från /mly/sekvens: bildernas id i ordning. Ogiltiga id tas bort. */
    fun sekvens(text: String): List<String> =
        ((objekt(text)["bilder"] as? JsonArray) ?: throw Gatubildsfel("bilder saknas"))
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> ID.matches(s) } }

    /** Id:t steg [steg] bort från [id] i sekvensen, eller null vid ändarna eller om bilden inte finns i den. */
    fun granne(sekvens: List<String>, id: String, steg: Int): String? {
        val i = sekvens.indexOf(id)
        if (i < 0) return null
        return sekvens.getOrNull(i + steg)
    }

    private fun objekt(text: String): JsonObject =
        runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw Gatubildsfel("svaret är inte giltig JSON") }

    private fun bild(o: JsonObject): Gatubild {
        fun s(k: String): String? = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun d(k: String): Double? = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        val id = s("id")?.takeIf { ID.matches(it) } ?: throw Gatubildsfel("id saknas eller är ogiltigt")
        val fotograf = s("fotograf")?.takeIf { it.isNotBlank() } ?: throw Gatubildsfel("$id: fotograf saknas")
        val licens = s("licens")?.takeIf { it.isNotBlank() } ?: throw Gatubildsfel("$id: licens saknas")
        val sida = s("sida")?.takeIf { it.startsWith("https://www.mapillary.com/") } ?: throw Gatubildsfel("$id: länken till Mapillary saknas")
        val tagen = s("tagen") ?: throw Gatubildsfel("$id: datum saknas")
        val lat = d("lat") ?: throw Gatubildsfel("$id: plats saknas")
        val lon = d("lon") ?: throw Gatubildsfel("$id: plats saknas")
        return Gatubild(id, lat, lon, tagen, fotograf, s("sekvens")?.takeIf { SEKVENS.matches(it) }, d("kompass"), sida, licens)
    }
}
