package se.pundaren.guide.app.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import se.pundaren.guide.app.Gatubildsvy

/**
 * Visar en gatubild från Mapillary. Upphovet (fotograf, datum, CC BY-SA 4.0, Mapillary) står alltid under
 * bilden, med länk till bildens sida hos Mapillary, som licensen och Mapillarys villkor kräver.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GatubildDialog(vy: Gatubildsvy, onBladdra: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Panel(onDismiss) {
        Text("Gatubild", color = GuideColors.Guide, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        when (vy) {
            Gatubildsvy.Letar -> Text("Letar efter närmaste bild …", color = GuideColors.OnSurface, fontSize = 15.sp)
            Gatubildsvy.IngenNara -> Text("Ingen gatubild inom 60 meter. Tryck närmare en grön linje.", color = GuideColors.OnSurface, fontSize = 15.sp)
            is Gatubildsvy.Fel -> Text(vy.skal, color = GuideColors.Error, fontSize = 14.sp)
            is Gatubildsvy.Visar -> {
                val bitmap = remember(vy.jpeg) { vy.jpeg?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
                if (bitmap != null) {
                    Image(
                        bitmap.asImageBitmap(), contentDescription = "Gatubild av ${vy.bild.fotograf}",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp), contentScale = ContentScale.Fit,
                    )
                } else {
                    Text("Bilden kunde inte hämtas.", color = GuideColors.Error, fontSize = 14.sp)
                }
                Text(vy.bild.upphov, color = GuideColors.OnSurface, fontSize = 13.sp)
                if (vy.index >= 0) Text("Bild ${vy.index + 1} av ${vy.sekvens.size} i sekvensen", color = GuideColors.OnSurfaceVariant, fontSize = 12.sp)
                if (vy.laddar) Text("Hämtar …", color = GuideColors.OnSurfaceVariant, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PillButton("◀ Föregående", enabled = vy.harForegaende && !vy.laddar) { onBladdra(-1) }
                    PillButton("Nästa ▶", enabled = vy.harNasta && !vy.laddar) { onBladdra(1) }
                    PillButton("Öppna på Mapillary") {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(vy.bild.sida))) }
                    }
                }
            }
        }
        PillButton("Stäng") { onDismiss() }
    }
}
