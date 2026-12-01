package se.pundaren.guide.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.kartlager.Gatubild
import se.pundaren.guide.kartlager.Gatubilder
import se.pundaren.guide.kartlager.Hamtsvar
import se.pundaren.guide.kartlager.Textsvar
import se.pundaren.guide.kartlager.http.HttpsHamtare

/** Vad gatubildsvisaren visar just nu. */
sealed interface Gatubildsvy {
    data object Letar : Gatubildsvy
    data object IngenNara : Gatubildsvy
    data class Fel(val skal: String) : Gatubildsvy
    /** [index] och [antal] gäller bildens sekvens, när den är känd (för föregående/nästa). */
    data class Visar(val bild: Gatubild, val jpeg: ByteArray?, val sekvens: List<String>, val laddar: Boolean = false) : Gatubildsvy {
        val index: Int get() = sekvens.indexOf(bild.id)
        val harForegaende: Boolean get() = index > 0
        val harNasta: Boolean get() = index >= 0 && index < sekvens.size - 1
        override fun equals(other: Any?): Boolean = other is Visar && other.bild == bild && other.sekvens == sekvens && other.laddar == laddar && (other.jpeg === jpeg)
        override fun hashCode(): Int = bild.hashCode()
    }
}

/**
 * Gatubilder från Mapillary (etapp 5). Allt går via ägarens kartproxy, som håller Mapillarys nyckel;
 * appen har ingen. Anrop görs bara när användaren själv trycker på kartan med Mapillary-lagret påslaget
 * och ingen navigering pågår. Visaren följer aldrig positionen. Inget sparas på enheten.
 */
class GatubildController(private val scope: CoroutineScope, private val log: (String) -> Unit) {
    private val _vy = MutableStateFlow<Gatubildsvy?>(null)
    val vy: StateFlow<Gatubildsvy?> = _vy.asStateFlow()
    private var jobb: Job? = null
    private var proxy: String? = null
    private val hamtare by lazy { HttpsHamtare("PundarensGuide/${BuildInfo.VERSION} (privat app; se.pundaren.guide)") }

    /** Letar närmaste bild kring [punkt]. Platsen skickas bara till ägarens proxy och vidare till Mapillary. */
    fun visaNara(punkt: GeoPoint, proxy: String) {
        val adress = Gatubilder.naraAdress(proxy, punkt.lat, punkt.lon) ?: return
        this.proxy = proxy
        kor(Gatubildsvy.Letar) {
            when (val svar = hamtare.hamtaText(adress)) {
                is Textsvar.Fel -> Gatubildsvy.Fel("Kunde inte fråga Mapillary via proxyn (${svar.skal})")
                is Textsvar.Text -> Gatubilder.nara(svar.text)?.let { visa(it, emptyList()) } ?: Gatubildsvy.IngenNara
            }
        }
    }

    /** Föregående (-1) eller nästa (+1) bild i samma sekvens. */
    fun bladdra(steg: Int) {
        val nu = _vy.value as? Gatubildsvy.Visar ?: return
        val id = Gatubilder.granne(nu.sekvens, nu.bild.id, steg) ?: return
        val p = proxy ?: return
        val adress = Gatubilder.bildAdress(p, id) ?: return
        kor(nu.copy(laddar = true)) {
            when (val svar = hamtare.hamtaText(adress)) {
                is Textsvar.Fel -> Gatubildsvy.Fel("Kunde inte hämta bilden (${svar.skal})")
                is Textsvar.Text -> visa(Gatubilder.bild(svar.text), nu.sekvens)
            }
        }
    }

    fun stang() {
        jobb?.cancel()
        _vy.value = null
    }

    private fun visa(bild: Gatubild, kandSekvens: List<String>): Gatubildsvy {
        val p = proxy ?: return Gatubildsvy.Fel("Proxyn saknas")
        val jpeg = Gatubilder.bildfilAdress(p, bild.id)?.let { a -> (hamtare.hamta(a) as? Hamtsvar.Bild)?.data }
        val sekvens = if (bild.id in kandSekvens) kandSekvens else bild.sekvens?.let { s ->
            Gatubilder.sekvensAdress(p, s)?.let { a -> (hamtare.hamtaText(a) as? Textsvar.Text)?.let { runCatching { Gatubilder.sekvens(it.text) }.getOrNull() } }
        }.orEmpty()
        return Gatubildsvy.Visar(bild, jpeg, sekvens)
    }

    private fun kor(forst: Gatubildsvy, arbete: () -> Gatubildsvy) {
        jobb?.cancel()
        _vy.value = forst
        jobb = scope.launch {
            val ny = try {
                withContext(Dispatchers.IO) { arbete() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("GATUBILD fel: ${e.javaClass.simpleName}")
                Gatubildsvy.Fel("Gatubilden kunde inte visas (${e.javaClass.simpleName})")
            }
            _vy.value = ny
        }
    }
}
