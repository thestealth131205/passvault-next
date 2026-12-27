package de.letheapp.passvaultnext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import de.letheapp.passvaultnext.crypto.Totp
import de.letheapp.passvaultnext.crypto.TotpCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Laufend aktualisierter TOTP-Code für [totpSecret] (docs/crypto-spec.md Abschnitt 19) — neu
 * berechnet zu jedem Sekundenwechsel, damit Restlaufzeit und Codewechsel sofort sichtbar sind.
 * `null`, wenn das Feld leer oder ungültig ist.
 */
@Composable
fun rememberTotpCode(totpSecret: String): TotpCode? {
    var code by remember(totpSecret) { mutableStateOf(Totp.currentCodeOrNull(totpSecret)) }
    LaunchedEffect(totpSecret) {
        if (totpSecret.isBlank()) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            code = Totp.currentCodeOrNull(totpSecret, now) ?: break
            delay(1000L - now % 1000L)
        }
    }
    return code
}

/** Großer Code mit Restlaufzeit-Balken und „Kopieren"-Knopf (Eintrags-Editor). */
@Composable
fun TotpCodeCard(code: TotpCode, caption: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            if (!caption.isNullOrBlank()) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = code.grouped,
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { copySensitiveToClipboard(context, "TOTP-Code", code.code) }) {
                    Text("Kopieren")
                }
            }
            LinearProgressIndicator(
                progress = { code.secondsRemaining.toFloat() / code.periodSeconds.toFloat() },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Text(
                text = "Gültig noch ${code.secondsRemaining} s",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * Kreis, der mit dem Ablaufen des aktuellen Codes leerer wird (volle Zeit = ganzer Ring, kurz vor
 * Ablauf fast leer) — für die Übersichtsliste aller Authenticator-Codes. Zeigt in der Mitte die
 * verbleibenden Sekunden als kleine Zahl.
 */
@Composable
fun TotpCountdownRing(code: TotpCode, modifier: Modifier = Modifier) {
    val fraction = code.secondsRemaining.toFloat() / code.periodSeconds.toFloat()
    val urgent = code.secondsRemaining <= 5
    Box(modifier = modifier.size(36.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = { fraction },
            modifier = Modifier.size(36.dp),
            strokeWidth = 3.dp,
            color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        Text(
            text = code.secondsRemaining.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Kopiert [text] in die Zwischenablage und markiert ihn als vertraulich
 * (`android.content.extra.IS_SENSITIVE`, ab Android 13 von der System-Vorschau verdeckt). Ab
 * Android 13 bestätigt das System das Kopieren selbst, davor ein kurzer Hinweis.
 */
fun copySensitiveToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    clipboard.setPrimaryClip(clip)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, "$label kopiert", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Liest einen QR-Code aus einem Bild (z. B. Screenshot der Einrichtungsseite) und liefert seinen
 * Text — bei TOTP-Einrichtungen ein `otpauth://totp/…`-Link. Läuft vollständig lokal (ZXing),
 * das Bild verlässt das Gerät nicht. `null`, wenn kein QR-Code gefunden wurde.
 */
suspend fun decodeQrCodeFromImage(context: Context, uri: Uri): String? = withContext(Dispatchers.Default) {
    val bitmap = loadScaledBitmap(context, uri) ?: return@withContext null
    try {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val source = RGBLuminanceSource(width, height, pixels)
        // Normal, dann invertiert (heller Code auf dunklem Grund) — jeweils mit zwei Binarisierern.
        decodeQr(source) ?: decodeQr(source.invert())
    } finally {
        bitmap.recycle()
    }
}

private fun decodeQr(source: LuminanceSource): String? {
    val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
    )
    for (bitmap in listOf(BinaryBitmap(HybridBinarizer(source)), BinaryBitmap(GlobalHistogramBinarizer(source)))) {
        try {
            return QRCodeReader().decode(bitmap, hints).text
        } catch (e: ReaderException) {
            // Nächsten Binarisierer versuchen.
        }
    }
    return null
}

/** Lädt das Bild herunterskaliert (längste Seite höchstens ~2048 px), damit große Fotos nicht den Speicher sprengen. */
private fun loadScaledBitmap(context: Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 2048) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}
