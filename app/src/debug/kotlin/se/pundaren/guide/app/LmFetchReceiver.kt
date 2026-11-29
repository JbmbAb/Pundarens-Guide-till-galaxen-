package se.pundaren.guide.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import se.pundaren.guide.online.JdkHttps
import se.pundaren.guide.online.Lantmateriet
import se.pundaren.guide.online.LantmaterietCheck
import se.pundaren.guide.online.OnlineException
import java.io.File
import kotlin.concurrent.thread

/*
 * Verkstadens hämtare, bara i felsökningsbygget. Lantmäteriets nedladdningstjänster kräver inloggning,
 * och inloggningen finns bara i appens nyckellager. Den här mottagaren låter verkstaden på datorn be
 * appen hämta en adress hos Lantmäteriet och spara svaret som en fil, utan att nycklarna lämnar enheten.
 *
 *   adb shell am broadcast -n se.pundaren.guide/se.pundaren.guide.app.LmFetchReceiver \
 *       --es url "https://api.lantmateriet.se/..." --es out "svar.json" [--es range "0-1048575"]
 *
 * Svaret hamnar i Android/data/se.pundaren.guide/files/lm/<out>, och bredvid skrivs <out>.status med
 * statuskod och storlek. Med range hämtas bara de byten ur filen: ortofotona har sina förminskningar först
 * i filen, så början av filen räcker när full upplösning inte behövs. Bara https och bara värdar under
 * lantmateriet.se godtas. Inloggningen skrivs
 * aldrig till någon fil eller logg.
 */
class LmFetchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val url = intent.getStringExtra("url") ?: return
        val name = (intent.getStringExtra("out") ?: return).takeIf { Regex("[A-Za-z0-9._-]{1,120}").matches(it) && !it.startsWith(".") } ?: return
        val viaKey = intent.getStringExtra("auth") == "nyckel"
        val range = intent.getStringExtra("range")?.takeIf { Regex("[0-9]+-[0-9]*").matches(it) }
        val app = context.applicationContext
        val dir = File(app.getExternalFilesDir(null), "lm").apply { mkdirs() }
        val target = File(dir, name)
        val status = File(dir, "$name.status")
        status.writeText("PÅGÅR\n")
        val pending = goAsync()
        thread(name = "lm-hamtare") {
            val lock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "guide:lm-hamtare")
            lock.acquire(30 * 60 * 1000L)
            // Mottagaren hålls öppen en stund så att systemet inte fryser appen mitt i en kort hämtning.
            val release = java.util.Timer(true).apply { schedule(object : java.util.TimerTask() { override fun run() { runCatching { pending.finish() } } }, 25_000) }
            try {
                val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")
                if (!ours(host)) throw OnlineException(0, "Bara Lantmäteriets värdar godtas.")
                val secrets = SecretStore(app) {}
                val login = if (viaKey) {
                    val key = secrets.get(Secret.LM_KEY)
                    val secret = secrets.get(Secret.LM_SECRET)
                    if (key == null || secret == null) throw OnlineException(0, "API-nyckel saknas i appen.")
                    "Bearer " + (LantmaterietCheck(JdkHttps()).token(key, secret) ?: throw OnlineException(0, "Åtkomstbevis nekades."))
                } else {
                    val user = secrets.get(Secret.LM_USER)
                    val password = secrets.get(Secret.LM_PASSWORD)
                    if (user == null || password == null) throw OnlineException(0, "Systemkonto saknas i appen.")
                    Lantmateriet.basic(user, password)
                }
                var last = 0L
                val bytes = JdkHttps(connectTimeoutMillis = 15_000, readTimeoutMillis = 120_000).download(
                    url, listOfNotNull("Authorization" to login, "Accept" to (intent.getStringExtra("accept") ?: "*/*"), range?.let { "Range" to "bytes=$it" }).toMap(), target, follow = ::ours,
                ) { done ->
                    if (done - last >= 8L * 1024 * 1024) { last = done; status.writeText("PÅGÅR $done\n") }
                }
                status.writeText("KLAR 200 $bytes\n")
            } catch (e: OnlineException) {
                status.writeText("FEL ${e.status} ${e.message}\n")
            } catch (e: Exception) {
                status.writeText("FEL 0 ${e.javaClass.simpleName}\n")
            } finally {
                release.cancel()
                runCatching { pending.finish() }
                if (lock.isHeld) lock.release()
            }
        }
    }

    private fun ours(host: String) = host == "lantmateriet.se" || host.endsWith(".lantmateriet.se")
}
