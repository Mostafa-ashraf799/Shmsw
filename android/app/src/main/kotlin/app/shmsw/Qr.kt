package app.shmsw

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter

/** What a scanned code contains. [open] is an https/mailto/tel/sms/geo link the user may choose to open; everything else is shown as text. */
data class QrInfo(val kind: String, val title: String, val detail: String, val raw: String, val open: String?, val slug: String? = null)

/** Offline QR decode/encode (ZXing core). Scanning never leaves the phone; nothing is sent anywhere until the user asks. */
object Qr {
    private val HINTS = mapOf<DecodeHintType, Any>(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))

    fun decode(jpegB64: String): String? {
        val bytes = runCatching { Base64.decode(jpegB64, Base64.NO_WRAP) }.getOrNull() ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return decodeBitmap(bmp)
    }

    fun decodeBitmap(b: Bitmap): String? = try {
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(b.width, b.height, px))), HINTS).text
    } catch (e: Exception) { null }

    fun encode(text: String, size: Int = 720): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8"))
        val px = IntArray(size * size) { if (m[it % size, it / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    private val WIFI_FIELD = Regex("(?:^|;)([TSPH]):((?:\\\\.|[^;\\\\])*)")

    fun classify(raw: String): QrInfo {
        val t = raw.trim()
        val lower = t.lowercase()
        val uri = runCatching { Uri.parse(t) }.getOrNull()
        return when {
            lower.startsWith("shmsw://connect") -> {
                val slug = uri?.getQueryParameter("slug")?.takeIf { Regex("^[a-z0-9][a-z0-9_-]{1,40}$").matches(it) }
                QrInfo("connect", "ربط خدمة في shmsw", slug ?: "رابط ربط غير صالح", t, null, slug)
            }
            lower.startsWith("https://") -> QrInfo("url", "رابط", "${uri?.host.orEmpty()}\n$t", t, t)
            lower.startsWith("http://") -> QrInfo("text", "رابط غير مشفّر (http)", "لا يُفتح تلقائياً لأنه غير آمن:\n$t", t, null)
            lower.startsWith("mailto:") -> QrInfo("mail", "بريد إلكتروني", t.substringAfter(':'), t, t)
            lower.startsWith("tel:") -> QrInfo("tel", "رقم هاتف", t.substringAfter(':'), t, t)
            lower.startsWith("smsto:") || lower.startsWith("sms:") -> QrInfo("sms", "رسالة نصية", t.substringAfter(':'), t, t)
            lower.startsWith("geo:") -> QrInfo("geo", "موقع", t.substringAfter(':'), t, t)
            lower.startsWith("wifi:") -> {
                val f = WIFI_FIELD.findAll(t.substring(5)).associate { it.groupValues[1] to it.groupValues[2].replace(Regex("\\\\(.)"), "$1") }
                QrInfo("wifi", "شبكة Wi-Fi", "الشبكة: ${f["S"].orEmpty()}\nكلمة المرور: ${f["P"]?.ifEmpty { null } ?: "بدون"}\nالتشفير: ${f["T"]?.ifEmpty { null } ?: "-"}", t, null)
            }
            lower.startsWith("begin:vcard") -> QrInfo("contact", "جهة اتصال", t.take(600), t, null)
            lower.startsWith("begin:vevent") -> QrInfo("event", "حدث تقويم", t.take(600), t, null)
            else -> QrInfo("text", "نص", t.take(600), t, null)
        }
    }
}
