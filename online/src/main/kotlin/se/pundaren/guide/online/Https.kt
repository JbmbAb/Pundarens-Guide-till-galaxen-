package se.pundaren.guide.online

import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import javax.net.ssl.HttpsURLConnection

/**
 * En nättjänst svarade inte som väntat. [status] är HTTP-koden, eller 0 när ingen kontakt fanns.
 *
 * Meddelandet innehåller aldrig adressen: Trafiklabs nycklar ligger i den, och ett felmeddelande kan
 * hamna i loggen eller på skärmen.
 */
class OnlineException(val status: Int, message: String) : IOException(message)

/** Porten mot nätet. Finns för att tjänsterna ska gå att prova utan nät. */
interface HttpPort {
    fun get(url: String, headers: Map<String, String> = emptyMap()): String
    fun post(url: String, headers: Map<String, String>, body: String): String

    /** Svaret som råa byte, för bilder. */
    fun bytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray = throw OnlineException(0, "Porten kan inte hämta bilder.")
}

/** Blockerande HTTPS-anrop ur JDK:n, ett i taget. Anropas från en bakgrundstråd. Bara https godtas. */
class JdkHttps(
    private val connectTimeoutMillis: Int = 6_000,
    private val readTimeoutMillis: Int = 20_000,
) : HttpPort {
    override fun get(url: String, headers: Map<String, String>): String = String(call("GET", url, headers, null), StandardCharsets.UTF_8)
    override fun post(url: String, headers: Map<String, String>, body: String): String = String(call("POST", url, headers, body), StandardCharsets.UTF_8)
    override fun bytes(url: String, headers: Map<String, String>): ByteArray = call("GET", url, headers, null)

    /**
     * Hämtar ett stort svar rakt till [target], utan att hålla det i minnet. Svarar med antalet byte.
     * En omdirigering följs bara om [follow] godkänner den nya värden, och aldrig till något annat än https.
     * Filen skrivs först som .del och byter namn när allt har kommit, så en halv fil ser aldrig färdig ut.
     */
    fun download(
        url: String,
        headers: Map<String, String>,
        target: java.io.File,
        follow: (host: String) -> Boolean = { false },
        progress: (bytes: Long) -> Unit = {},
    ): Long {
        var next = url
        repeat(4) {
            val uri = URI(next)
            if (uri.scheme != "https") throw OnlineException(0, "Bara https godtas.")
            val host = uri.host.orEmpty()
            val connection = try {
                uri.toURL().openConnection() as HttpsURLConnection
            } catch (e: IOException) {
                throw OnlineException(0, "Ingen kontakt med $host.")
            }
            try {
                connection.connectTimeout = connectTimeoutMillis
                connection.readTimeout = readTimeoutMillis
                connection.useCaches = false
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                val status = connection.responseCode
                if (status in 301..308 && status != 304) {
                    val location = connection.getHeaderField("Location")?.let { uri.resolve(it) }
                    if (location == null || location.scheme != "https" || !follow(location.host.orEmpty())) throw OnlineException(status, "$host svarade $status.")
                    next = location.toString()
                    return@repeat
                }
                if (status !in 200..299) throw OnlineException(status, "$host svarade $status.")
                val part = java.io.File(target.path + ".del")
                var total = 0L
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            total += n
                            progress(total)
                        }
                    }
                }
                target.delete()
                if (!part.renameTo(target)) throw OnlineException(0, "Filen gick inte att spara.")
                return total
            } catch (e: OnlineException) {
                throw e
            } catch (e: IOException) {
                throw OnlineException(0, "Ingen kontakt med $host.")
            } finally {
                connection.disconnect()
            }
        }
        throw OnlineException(0, "För många omdirigeringar.")
    }

    private fun call(method: String, url: String, headers: Map<String, String>, body: String?): ByteArray {
        val uri = URI(url)
        if (uri.scheme != "https") throw OnlineException(0, "Bara https godtas.")
        val host = uri.host.orEmpty()
        val connection = try {
            uri.toURL().openConnection() as HttpsURLConnection
        } catch (e: IOException) {
            throw OnlineException(0, "Ingen kontakt med $host.")
        }
        try {
            connection.requestMethod = method
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw OnlineException(status, "$host svarade $status.")
            return connection.inputStream.use { it.readNBytes(MAX_RESPONSE_BYTES) }
        } catch (e: OnlineException) {
            throw e
        } catch (e: IOException) {
            // Undantagets egen text kan innehålla adressen med nyckeln och förs därför inte vidare.
            throw OnlineException(0, "Ingen kontakt med $host.")
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        const val USER_AGENT = "PundarensGuide/0.7 (Android)"
    }
}
