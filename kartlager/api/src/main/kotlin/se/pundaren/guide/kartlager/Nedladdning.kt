package se.pundaren.guide.kartlager

import java.io.File
import java.time.LocalDate

/** Svaret på en hämtning: bilden, eller ett fel som stoppar (fel status, fel innehållstyp …). */
sealed interface Hamtsvar {
    class Bild(val data: ByteArray) : Hamtsvar
    data class Fel(val skal: String, val forsokIgen: Boolean) : Hamtsvar
}

/** Hämtar en adress. Implementeras av :kartlager:http (https) och av tester. */
fun interface Hamtare {
    fun hamta(adress: String): Hamtsvar
}

data class Framsteg(val klara: Long, val totalt: Long, val byte: Long)

sealed interface Nedladdningsresultat {
    data class Klar(val fil: File, val rutor: Int, val byte: Long) : Nedladdningsresultat
    data class Nekad(val skal: String) : Nedladdningsresultat
    data class Misslyckad(val skal: String) : Nedladdningsresultat
    data object Avbruten : Nedladdningsresultat
}

/**
 * Laddar ner ett område till en PMTiles-fil, men bara om [OfflineGrind] släpper igenom planen.
 * Hämtar en ruta i taget med en kort paus, för att inte belasta källan. Filen blir synlig först
 * när den är komplett; ett avbrott lämnar inget halvfärdigt efter sig.
 *
 * [kor] kastar aldrig: fel i hämtning eller skrivning (full disk, namnbyte som misslyckas …) blir
 * [Nedladdningsresultat.Misslyckad], så att en valfri kartnedladdning aldrig kan fälla navigeringen.
 */
class Nedladdning(
    private val hamtare: Hamtare,
    private val pausMs: Long = 50,
    private val sov: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun kor(
        plan: Nedladdningsplan,
        proxy: String?,
        idag: LocalDate,
        ut: File,
        avbruten: () -> Boolean = { false },
        framsteg: (Framsteg) -> Unit = {},
    ): Nedladdningsresultat {
        when (val b = OfflineGrind.prova(plan, idag, proxy)) {
            is Grindbesked.Nekad -> return Nedladdningsresultat.Nekad(b.skal)
            Grindbesked.Tillaten -> Unit
        }
        return try {
            hamtaOchSkriv(plan, proxy, idag, ut, avbruten, framsteg)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Nedladdningsresultat.Avbruten
        } catch (e: Exception) {
            Nedladdningsresultat.Misslyckad("${plan.lager.titel}: kunde inte hämta eller spara (${e.javaClass.simpleName}${e.message?.let { ": $it" }.orEmpty()})")
        }
    }

    private fun hamtaOchSkriv(
        plan: Nedladdningsplan,
        proxy: String?,
        idag: LocalDate,
        ut: File,
        avbruten: () -> Boolean,
        framsteg: (Framsteg) -> Unit,
    ): Nedladdningsresultat {
        val l = plan.lager
        val totalt = plan.antalRutor
        var klara = 0L
        var byte = 0L
        ut.parentFile?.mkdirs()
        PmtilesSkrivare(ut, l.bildtyp).use { skrivare ->
            for (ruta in Rutor.rutor(plan.omrade, plan.zoom)) {
                if (avbruten()) return Nedladdningsresultat.Avbruten
                val adress = Adresser.rutadress(l, proxy, plan.ar, ruta) ?: return Nedladdningsresultat.Nekad("${l.titel}: ingen adress (proxy?)")
                var svar = hamtare.hamta(adress)
                var forsok = 1
                while (svar is Hamtsvar.Fel && svar.forsokIgen && forsok < 3) {
                    sov(500L * forsok); forsok++
                    if (avbruten()) return Nedladdningsresultat.Avbruten
                    svar = hamtare.hamta(adress)
                }
                when (svar) {
                    is Hamtsvar.Fel -> return Nedladdningsresultat.Misslyckad("${l.titel} ${ruta.z}/${ruta.x}/${ruta.y}: ${svar.skal}")
                    is Hamtsvar.Bild -> { skrivare.lagg(ruta, svar.data); byte += svar.data.size }
                }
                klara++
                framsteg(Framsteg(klara, totalt, byte))
                if (pausMs > 0) sov(pausMs)
            }
            skrivare.avsluta(plan.omrade, metadata(plan, idag))
            return Nedladdningsresultat.Klar(ut, skrivare.antalRutor, ut.length())
        }
    }

    private fun metadata(plan: Nedladdningsplan, idag: LocalDate): String {
        val l = plan.lager
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
        return "{" + listOf(
            "name" to q(l.titel + (plan.ar?.let { " $it" } ?: "")),
            "attribution" to q(l.upphov),
            "license" to q(l.licens.namn),
            "license_source" to q(l.licens.kalla),
            "offline_grund" to q(l.offline.grund),
            "lager" to q(l.id),
            "nedladdad" to q(idag.toString()),
            "format" to q(if (l.bildtyp == Bildtyp.JPEG) "jpg" else "png"),
            "type" to q(if (l.grupp == Grupp.BAKGRUND) "baselayer" else "overlay"),
        ).joinToString(",") { (k, v) -> q(k) + ":" + v } + "}"
    }
}

/**
 * Målfiler som någon nedladdning skriver till just nu, för hela processen. En ny kontroller (efter
 * till exempel en rotation) kan inte starta en andra skrivning till samma fil medan den gamla
 * fortfarande håller på att avbrytas.
 */
object Malfiler {
    private val upptagna = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun nyckel(f: File): String = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)

    /** true om filen var ledig och nu är reserverad. */
    fun reservera(f: File): Boolean = upptagna.add(nyckel(f))

    fun slapp(f: File) { upptagna.remove(nyckel(f)) }
}
