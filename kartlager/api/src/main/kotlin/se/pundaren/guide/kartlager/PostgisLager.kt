package se.pundaren.guide.kartlager

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** En geometritabell i ägarens lokala PostGIS, exponerad som MVT via kartproxyn. */
data class PostgisLager(
    val id: String,
    val schema: String,
    val tabell: String,
    val geometri: String,
    val srid: Int,
    val typ: String,
    val rutor: String,
)

class PostgisFel(message: String) : IllegalArgumentException(message)

/** Adresser och tolkning för lokal PostGIS via kartproxyn. Inga databasuppgifter finns i appen. */
object Postgis {
    private val json = Json { ignoreUnknownKeys = true }
    private val ID = Regex("^[A-Za-z_][A-Za-z0-9_]{0,62}\\.[A-Za-z_][A-Za-z0-9_]{0,62}$")
    private val NAMN = Regex("^[A-Za-z_][A-Za-z0-9_]{0,62}$")

    fun lagerAdress(proxy: String): String? =
        Adresser.normaliseraProxy(proxy)?.let { "$it/postgis/lager" }

    fun rutMall(proxy: String, id: String): String? =
        Adresser.normaliseraProxy(proxy)?.takeIf { ID.matches(id) }?.let { "$it/postgis/tiles/$id/{z}/{x}/{y}.mvt" }

    /** Tolkar JSON-svaret från /postgis/lager. Ogiltiga eller ofullständiga poster hoppas över. */
    fun parseLager(text: String): List<PostgisLager> {
        val rot = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            throw PostgisFel("svaret är inte giltig JSON: ${e.javaClass.simpleName}")
        } ?: throw PostgisFel("svaret är inte ett JSON-objekt")
        val arr = (rot["lager"] as? JsonArray) ?: throw PostgisFel("fältet lager saknas")
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val schema = o.str("schema") ?: return@mapNotNull null
            val tabell = o.str("tabell") ?: return@mapNotNull null
            val geometri = o.str("geometri") ?: return@mapNotNull null
            val id = o.str("id") ?: "$schema.$tabell"
            if (!ID.matches(id) || !NAMN.matches(schema) || !NAMN.matches(tabell) || !NAMN.matches(geometri)) {
                return@mapNotNull null
            }
            if (id != "$schema.$tabell") return@mapNotNull null
            val srid = (o["srid"] as? JsonPrimitive)?.intOrNull ?: 0
            val typ = o.str("typ") ?: "GEOMETRY"
            val rutor = o.str("rutor") ?: "/postgis/tiles/$id/{z}/{x}/{y}.mvt"
            PostgisLager(id = id, schema = schema, tabell = tabell, geometri = geometri, srid = srid, typ = typ, rutor = rutor)
        }
    }

    private fun JsonObject.str(nyckel: String): String? =
        (this[nyckel] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
