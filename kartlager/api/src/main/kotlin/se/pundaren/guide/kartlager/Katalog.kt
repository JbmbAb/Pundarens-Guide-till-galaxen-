package se.pundaren.guide.kartlager

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.time.LocalDate

/** Om ett lager får laddas ner för offline. Bara [TILLATEN] öppnar nedladdningen. */
enum class OfflineStatus { TILLATEN, FORBJUDEN, NOT_VERIFIED }

/** Grindens statusar (startprompten): aldrig PASS utan bevis. */
enum class Verifieringsstatus { ACCEPT, REVISE, REJECT, NOT_VERIFIED, MISSING }

enum class Grupp { BAKGRUND, OVERLAGG }

/** XYZ och WMS är rasterbilder. VEKTOR är vektorrutor (Mapillary-täckning) som ritas som linjer och punkter. */
enum class Lagertyp { XYZ, WMS, VEKTOR }

data class Licens(val namn: String, val url: String, val kalla: String)

data class OfflineBesked(val status: OfflineStatus, val grund: String, val kalla: String)

data class Verifiering(val status: Verifieringsstatus, val http: Int?, val datum: String, val metod: String)

/** Ett årtal för ett historiskt lager: [kod] sätts in i mallen i stället för {ar}. */
data class Arval(val ar: String, val kod: String, val tackning: Verifieringsstatus)

/**
 * Ett kartlager ur katalogen. Allt som visas om licens och upphov kommer härifrån, och ingenting
 * gissas: saknas ett obligatoriskt fält vägrar [Katalog.parse] hela katalogen.
 */
data class Kartlager(
    val id: String,
    val titel: String,
    val utgivare: String,
    val grupp: Grupp,
    val typ: Lagertyp,
    /** XYZ-mall med {z}/{x}/{y}, ev. {proxy} och {ar}. Null för WMS. */
    val mall: String?,
    /** WMS-tjänstens adress, lagernamn och bildformat. Null för XYZ. */
    val wmsUrl: String?,
    val wmsLager: String?,
    val format: String,
    val kraverProxy: Boolean,
    val minZoom: Int,
    val maxZoom: Int,
    val snittBytePerRuta: Long,
    val upphov: String,
    val licens: Licens,
    val licensnot: String?,
    val giltigTill: LocalDate?,
    val giltighetsnot: String?,
    val offline: OfflineBesked,
    val ar: List<Arval>,
    val verifiering: Verifiering,
    /** Visare som öppnas vid tryck på kartan när lagret är på, t.ex. "mapillary" (gatubilder). */
    val visare: String? = null,
) {
    val harArval: Boolean get() = ar.isNotEmpty()
    val bildtyp: Bildtyp get() = if (format.contains("jpeg") || mall?.endsWith(".jpg") == true) Bildtyp.JPEG else Bildtyp.PNG

    /** Tjänsten har upphört (t.ex. Lantmäteriets fria terrängkarta efter 2026-12-31). */
    fun upphort(idag: LocalDate): Boolean = giltigTill != null && idag.isAfter(giltigTill)
}

enum class Bildtyp(val pmtilesTyp: Int, val mime: String) { PNG(2, "image/png"), JPEG(3, "image/jpeg") }

class Katalogfel(message: String) : IllegalArgumentException(message)

data class Katalog(val version: Int, val verifierad: String, val lager: List<Kartlager>) {
    fun lager(id: String): Kartlager? = lager.firstOrNull { it.id == id }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        /** Visare som appen har. Okända vägras, så att katalogen aldrig lovar något appen inte kan visa. */
        val KANDA_VISARE = setOf("mapillary")

        /** Läser katalogen. Kastar [Katalogfel] med lagrets id om något fält saknas eller är fel. */
        fun parse(text: String): Katalog {
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw Katalogfel("katalogen är inte giltig JSON: ${it.message}") }
            val version = root.int("version", "katalog")
            if (version != 1) throw Katalogfel("okänd katalogversion $version")
            val lista = (root["lager"] as? JsonArray) ?: throw Katalogfel("katalog: fältet lager saknas")
            val lager = lista.map { lagret(it.jsonObject) }
            val dubbletter = lager.groupBy { it.id }.filterValues { it.size > 1 }.keys
            if (dubbletter.isNotEmpty()) throw Katalogfel("dubbla id: $dubbletter")
            return Katalog(version, root.str("verifierad", "katalog"), lager)
        }

        private fun lagret(o: JsonObject): Kartlager {
            val id = o.str("id", "lager")
            val typ = when (val t = o.str("typ", id)) {
                "xyz" -> Lagertyp.XYZ
                "wms" -> Lagertyp.WMS
                "vektor" -> Lagertyp.VEKTOR
                else -> throw Katalogfel("$id: okänd typ $t (wmts nås som xyz via mallen)")
            }
            val grupp = when (val g = o.str("grupp", id)) {
                "bakgrund" -> Grupp.BAKGRUND
                "overlagg" -> Grupp.OVERLAGG
                else -> throw Katalogfel("$id: okänd grupp $g")
            }
            val zoom = (o["zoom"] as? JsonArray)?.map { it.jsonPrimitiveInt(id) } ?: throw Katalogfel("$id: zoom saknas")
            if (zoom.size != 2 || zoom[0] < 0 || zoom[1] > 22 || zoom[0] > zoom[1]) throw Katalogfel("$id: ogiltigt zoomintervall $zoom")
            val mall = o.strOrNull("mall")
            val url = o.strOrNull("url")
            val kraverProxy = (o["kraverProxy"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: throw Katalogfel("$id: kraverProxy saknas")
            when (typ) {
                Lagertyp.XYZ, Lagertyp.VEKTOR -> {
                    if (mall == null || !mall.contains("{z}") || !mall.contains("{x}") || !mall.contains("{y}")) throw Katalogfel("$id: xyz-mall utan {z}/{x}/{y}")
                    if (kraverProxy != mall.startsWith("{proxy}/")) throw Katalogfel("$id: kraverProxy stämmer inte med mallen")
                    if (!kraverProxy && !mall.startsWith("https://")) throw Katalogfel("$id: bara https tillåts")
                }
                Lagertyp.WMS -> {
                    if (url == null || !url.startsWith("https://") || url.contains("?")) throw Katalogfel("$id: wms-url måste vara https utan frågedel")
                    if (o.strOrNull("wmsLager").isNullOrBlank()) throw Katalogfel("$id: wmsLager saknas")
                    if (kraverProxy) throw Katalogfel("$id: wms via proxy anges som xyz-mall")
                }
            }
            val licens = (o["licens"] as? JsonObject)?.let {
                Licens(it.str("namn", "$id.licens"), it.str("url", "$id.licens"), it.str("kalla", "$id.licens"))
            } ?: throw Katalogfel("$id: licens saknas")
            if (!licens.kalla.startsWith("https://")) throw Katalogfel("$id: licensens källa måste vara en https-adress")
            val offline = (o["offline"] as? JsonObject)?.let {
                val s = it.str("status", "$id.offline")
                OfflineBesked(
                    runCatching { OfflineStatus.valueOf(s) }.getOrElse { throw Katalogfel("$id: okänd offlinestatus $s") },
                    it.str("grund", "$id.offline"), it.str("kalla", "$id.offline"),
                )
            } ?: throw Katalogfel("$id: offline saknas")
            if (!offline.kalla.startsWith("https://")) throw Katalogfel("$id: offlinebeskedets källa måste vara en https-adress")
            val ver = (o["verifiering"] as? JsonObject)?.let {
                val s = it.str("status", "$id.verifiering")
                Verifiering(
                    runCatching { Verifieringsstatus.valueOf(s) }.getOrElse { throw Katalogfel("$id: okänd verifieringsstatus $s") },
                    (it["http"] as? JsonPrimitive)?.intOrNull, it.str("datum", "$id.verifiering"), it.str("metod", "$id.verifiering"),
                )
            } ?: throw Katalogfel("$id: verifiering saknas")
            val ar = (o["ar"] as? JsonArray)?.map { e ->
                val a = e.jsonObject
                val t = a.strOrNull("tackningOrsa") ?: "NOT_VERIFIED"
                Arval(a.str("ar", "$id.ar"), a.str("kod", "$id.ar"), runCatching { Verifieringsstatus.valueOf(t) }.getOrElse { throw Katalogfel("$id: okänd täckning $t") })
            }.orEmpty()
            val visare = o.strOrNull("visare")
            if (visare != null && visare !in KANDA_VISARE) throw Katalogfel("$id: okänd visare $visare")
            if (typ == Lagertyp.VEKTOR) {
                if (offline.status == OfflineStatus.TILLATEN) throw Katalogfel("$id: vektorlager kan inte laddas ner (offline måste vara FORBJUDEN eller NOT_VERIFIED)")
                if (visare == null) throw Katalogfel("$id: vektorlager kräver en visare")
            }
            val malltext = mall ?: ""
            if (ar.isNotEmpty() != malltext.contains("{ar}")) throw Katalogfel("$id: {ar} i mallen och listan ar måste följas åt")
            val upphov = o.str("upphov", id)
            if (upphov.isBlank()) throw Katalogfel("$id: upphov får inte vara tomt")
            return Kartlager(
                id = id, titel = o.str("titel", id), utgivare = o.str("utgivare", id), grupp = grupp, typ = typ,
                mall = mall, wmsUrl = url, wmsLager = o.strOrNull("wmsLager"),
                format = o.strOrNull("format") ?: if (malltext.endsWith(".jpg")) "image/jpeg" else "image/png",
                kraverProxy = kraverProxy, minZoom = zoom[0], maxZoom = zoom[1],
                snittBytePerRuta = (o["snittBytePerRuta"] as? JsonPrimitive)?.longOrNull ?: throw Katalogfel("$id: snittBytePerRuta saknas"),
                upphov = upphov, licens = licens, licensnot = o.strOrNull("licensnot"),
                giltigTill = o.strOrNull("giltigTill")?.let { runCatching { LocalDate.parse(it) }.getOrElse { _ -> throw Katalogfel("$id: ogiltigt giltigTill $it") } },
                giltighetsnot = o.strOrNull("giltighetsnot"), offline = offline, ar = ar, verifiering = ver,
                visare = visare,
            )
        }

        private fun JsonObject.strOrNull(key: String): String? = when (val e = this[key]) {
            null, is JsonNull -> null
            is JsonPrimitive -> if (e.isString) e.content else null
            else -> null
        }
        private fun JsonObject.str(key: String, where: String): String = strOrNull(key) ?: throw Katalogfel("$where: fältet $key saknas")
        private fun JsonObject.int(key: String, where: String): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: throw Katalogfel("$where: fältet $key saknas")
        private fun JsonElement.jsonPrimitiveInt(where: String): Int = (this as? JsonPrimitive)?.intOrNull ?: throw Katalogfel("$where: zoom måste vara heltal")
    }
}
