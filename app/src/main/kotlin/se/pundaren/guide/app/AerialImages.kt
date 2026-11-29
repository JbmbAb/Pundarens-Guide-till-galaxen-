package se.pundaren.guide.app

import android.content.Context
import java.io.File

/**
 * Flygbilder på enheten. Varje fil är ett färdigt kartplattspaket (MBTiles) som verkstaden har gjort av
 * Lantmäteriets ortofoton (tools/verkstad/10-flygbild.sh) och lagt i mappen:
 *
 *   Android/data/se.pundaren.guide/files/flygbild/<namn>.mbtiles
 *
 * Kartläget Flygbild visas bara när minst en sådan fil finns. Bilderna läses från filen, utan nät.
 */
object AerialImages {
    const val FOLDER = "flygbild"

    fun files(context: Context): List<File> =
        File(context.getExternalFilesDir(null) ?: context.filesDir, FOLDER)
            // Appen skapar mappen själv. En mapp som adb har skapat ägs inte av appen och går inte att läsa.
            .apply { mkdirs() }
            .listFiles { f -> f.isFile && f.extension == "mbtiles" && f.length() > 0 }
            ?.sortedBy { it.name }
            .orEmpty()
}
