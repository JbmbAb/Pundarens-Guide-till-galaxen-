package se.pundaren.guide.kartlager.http

import se.pundaren.guide.kartlager.Hamtare
import se.pundaren.guide.kartlager.Hamtsvar
import se.pundaren.guide.kartlager.TextHamtare
import se.pundaren.guide.kartlager.Textsvar
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Hämtar en kartruta över https med JDK:ns HttpURLConnection. Skickar ett eget User-Agent som
 * namnger appen (OSMF:s och andra källors krav), följer inga omdirigeringar till http och godtar
 * bara bildsvar. Ingen nyckel och ingen token skickas härifrån: Lantmäteriets lager går via ägarens
 * kartproxy, som håller nyckeln.
 */
class HttpsHamtare(
    private val userAgent: String,
    private val timeoutMs: Int = 20_000,
    private val maxByte: Int = 4 * 1024 * 1024,
) : Hamtare, TextHamtare {
    init { require(userAgent.isNotBlank() && !userAgent.startsWith("Java")) { "eget User-Agent krävs" } }

    override fun hamta(adress: String): Hamtsvar {
        if (!adress.startsWith("https://")) return Hamtsvar.Fel("bara https tillåts", forsokIgen = false)
        val conn = try {
            URI(adress).toURL().openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return Hamtsvar.Fel("ogiltig adress: ${e.javaClass.simpleName}", forsokIgen = false)
        }
        return try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "image/png,image/jpeg;q=0.9,*/*;q=0.1")
            val status = conn.responseCode
            when {
                status == 429 || status >= 500 -> Hamtsvar.Fel("HTTP $status", forsokIgen = true)
                status != 200 -> Hamtsvar.Fel("HTTP $status", forsokIgen = false)
                else -> {
                    val typ = conn.contentType.orEmpty().lowercase()
                    if (!typ.startsWith("image/")) {
                        Hamtsvar.Fel("svaret är inte en bild ($typ)", forsokIgen = false)
                    } else {
                        val data = conn.inputStream.use { it.readNBytes(maxByte + 1) }
                        if (data.size > maxByte) Hamtsvar.Fel("rutan är större än $maxByte byte", forsokIgen = false) else Hamtsvar.Bild(data)
                    }
                }
            }
        } catch (e: IOException) {
            Hamtsvar.Fel("nätfel: ${e.javaClass.simpleName}", forsokIgen = true)
        } finally {
            conn.disconnect()
        }
    }

    /** Hämtar JSON över https (gatubilder via kartproxyn). Kastar aldrig; fel blir [Textsvar.Fel]. */
    override fun hamtaText(adress: String): Textsvar {
        if (!adress.startsWith("https://")) return Textsvar.Fel("bara https tillåts")
        val conn = try {
            URI(adress).toURL().openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return Textsvar.Fel("ogiltig adress: ${e.javaClass.simpleName}")
        }
        return try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "application/json")
            val status = conn.responseCode
            if (status != 200) {
                Textsvar.Fel("HTTP $status")
            } else if (!conn.contentType.orEmpty().lowercase().startsWith("application/json")) {
                Textsvar.Fel("svaret är inte JSON")
            } else {
                val data = conn.inputStream.use { it.readNBytes(maxByte + 1) }
                if (data.size > maxByte) Textsvar.Fel("svaret är för stort") else Textsvar.Text(data.decodeToString())
            }
        } catch (e: Exception) {
            Textsvar.Fel("nätfel: ${e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }
}
