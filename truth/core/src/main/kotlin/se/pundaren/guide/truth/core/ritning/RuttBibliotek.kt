package se.pundaren.guide.truth.core.ritning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import se.pundaren.guide.truth.api.GeoPoint
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Favoritlistan: sparade rutter, egna genvägar och markeringar att undvika eller föredra. En JSON-fil
 * i appens interna lagring. Skrivs atomärt (temporär fil och namnbyte), så att ett avbrott aldrig
 * lämnar en halv lista. En fil som inte går att läsa raderas inte: den flyttas undan som
 * `<namn>.trasig-<tid>` och listan börjar om tom, så att inget försvinner tyst.
 */
class RuttBibliotek(
    private val file: File,
    private val clock: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val log: (String) -> Unit = {},
) {
    private var items: List<SparadPost> = load()

    /** Alla poster: favoriter först, sedan senast ändrad först. */
    fun all(): List<SparadPost> = items.sortedWith(compareByDescending<SparadPost> { it.favorit }.thenByDescending { it.andradUtc })

    fun ofKind(slag: Slag): List<SparadPost> = all().filter { it.slag == slag }

    /** Aktiva poster av ett slag, de som ruttningen ska ta hänsyn till. */
    fun active(slag: Slag): List<SparadPost> = ofKind(slag).filter { it.aktiv }

    fun get(id: String): SparadPost? = items.firstOrNull { it.id == id }

    fun add(
        slag: Slag, namn: String, grund: Grund, linje: List<GeoPoint>, profil: Profil = Profil.GANG,
        punkter: List<GeoPoint> = emptyList(), favorit: Boolean = false,
    ): SparadPost {
        require(linje.isNotEmpty()) { "En sparad post måste ha minst en punkt" }
        val now = clock().toString()
        val post = SparadPost(
            id = newId(), slag = slag, namn = cleanName(namn, slag), grund = grund, profil = profil,
            linje = linje.map(Punkt::of), punkter = punkter.map(Punkt::of), favorit = favorit, aktiv = true,
            skapadUtc = now, andradUtc = now,
        )
        items = items + post
        save()
        return post
    }

    fun rename(id: String, namn: String): SparadPost? = update(id) { it.copy(namn = cleanName(namn, it.slag)) }
    fun setFavorite(id: String, favorit: Boolean): SparadPost? = update(id) { it.copy(favorit = favorit) }
    fun setActive(id: String, aktiv: Boolean): SparadPost? = update(id) { it.copy(aktiv = aktiv) }

    fun delete(id: String): Boolean {
        val before = items.size
        items = items.filterNot { it.id == id }
        if (items.size == before) return false
        save()
        return true
    }

    private fun update(id: String, change: (SparadPost) -> SparadPost): SparadPost? {
        val old = get(id) ?: return null
        val new = change(old).copy(andradUtc = clock().toString())
        items = items.map { if (it.id == id) new else it }
        save()
        return new
    }

    private fun cleanName(namn: String, slag: Slag): String =
        namn.replace(Regex("[\\p{Cntrl}]"), " ").trim().take(MAX_NAME).ifBlank { slag.label }

    private fun load(): List<SparadPost> {
        if (!file.isFile) return emptyList()
        return try {
            decode(file.readText())
        } catch (e: Exception) {
            val aside = File(file.parentFile, "${file.name}.trasig-${clock().toEpochMilli()}")
            val moved = file.renameTo(aside)
            log("BIBLIOTEK kunde inte läsas (${e.javaClass.simpleName}); ${if (moved) "flyttad till ${aside.name}" else "kunde inte flyttas undan"}, börjar tomt")
            emptyList()
        }
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(encode(items))
        if (!tmp.renameTo(file)) {
            // Vissa filsystem byter inte namn över en befintlig fil.
            file.delete()
            check(tmp.renameTo(file)) { "Kunde inte spara favoritlistan" }
        }
    }

    companion object {
        const val VERSION = 1
        const val MAX_NAME = 80

        fun encode(items: List<SparadPost>): String = Json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("version", VERSION)
                put("poster", buildJsonArray { items.forEach { add(encodeItem(it)) } })
            },
        )

        private fun points(list: List<Punkt>) = buildJsonArray {
            list.forEach { add(buildJsonArray { add(JsonPrimitive(it.lat)); add(JsonPrimitive(it.lon)) }) }
        }

        private fun encodeItem(p: SparadPost) = buildJsonObject {
            put("id", p.id)
            put("slag", p.slag.name)
            put("namn", p.namn)
            put("grund", p.grund.name)
            put("profil", p.profil.name)
            put("linje", points(p.linje))
            put("punkter", points(p.punkter))
            put("favorit", p.favorit)
            put("aktiv", p.aktiv)
            put("skapad_utc", p.skapadUtc)
            put("andrad_utc", p.andradUtc)
        }

        fun decode(text: String): List<SparadPost> {
            val root = Json.parseToJsonElement(text).jsonObject
            val version = root["version"]?.jsonPrimitive?.content?.toIntOrNull()
            require(version == VERSION) { "Okänd version $version" }
            return root["poster"]?.jsonArray.orEmpty().map { decodeItem(it.jsonObject) }
        }

        private fun decodePoints(a: JsonArray?): List<Punkt> = a.orEmpty().map { e ->
            val pair = e.jsonArray
            val lat = pair[0].jsonPrimitive.doubleOrNull ?: error("lat saknas")
            val lon = pair[1].jsonPrimitive.doubleOrNull ?: error("lon saknas")
            require(lat in -90.0..90.0 && lon in -180.0..180.0) { "Koordinat utanför jorden" }
            Punkt(lat, lon)
        }

        private fun decodeItem(o: JsonObject): SparadPost {
            fun s(k: String) = o[k]?.jsonPrimitive?.content ?: error("$k saknas")
            return SparadPost(
                id = s("id"), slag = Slag.valueOf(s("slag")), namn = s("namn"), grund = Grund.valueOf(s("grund")),
                profil = o["profil"]?.jsonPrimitive?.content?.let(Profil::valueOf) ?: Profil.GANG,
                linje = decodePoints(o["linje"]?.jsonArray).also { require(it.isNotEmpty()) { "tom linje" } },
                punkter = decodePoints(o["punkter"]?.jsonArray),
                favorit = o["favorit"]?.jsonPrimitive?.booleanOrNull ?: false,
                aktiv = o["aktiv"]?.jsonPrimitive?.booleanOrNull ?: true,
                skapadUtc = s("skapad_utc"), andradUtc = s("andrad_utc"),
            )
        }
    }
}
