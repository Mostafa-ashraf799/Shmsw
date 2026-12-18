package app.shmsw

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject

/** "الأجهزة المرتبطة": the serial number + link password that sign the user into shmsw code (and other linked clients). */
@Composable
fun LinkedScreen(vm: ChatViewModel) = Page(vm, "الأجهزة المرتبطة") {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var serial by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    fun fmt(s: String) = s.chunked(4).joinToString("-")
    fun copy(label: String, v: String) {
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, v))
    }
    fun load() = scope.launch {
        error = null
        runCatching { vm.api.linkInfo() }.onSuccess { o ->
            serial = o.optString("serial").ifBlank { null }
            info = if (serial == null) "" else "آخر تجديد لكلمة السر: " + o.optString("rotated_at").take(10) +
                (o.optString("last_used_at").takeIf { it.isNotBlank() && it != "null" }?.let { " · آخر دخول: " + it.take(10) } ?: "")
        }.onFailure { error = it.message }
    }
    LaunchedEffect(Unit) { load() }
    fun rotate() = scope.launch {
        busy = true; error = null
        runCatching { vm.api.rotateLink() }.onSuccess { serial = it.getString("serial"); secret = it.getString("secret"); info = "كلمة سر جديدة. الأجهزة المتصلة بالكلمة القديمة تبقى مسجّلة حتى تخرج منها." }
            .onFailure { error = it.message }
        busy = false
    }

    Text("اربط موقع shmsw code وأي جهاز آخر بحسابك بدون تسجيل دخول ولا إنشاء حساب: افتح الموقع وأدخل الرقم التسلسلي وكلمة سر الربط.", fontSize = 14.sp, modifier = Modifier.padding(bottom = 12.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("الرقم التسلسلي", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(serial?.let { fmt(it) } ?: "لم يُنشأ بعد", Modifier.weight(1f), fontSize = 22.sp, fontFamily = FontFamily.Monospace)
                if (serial != null) TextButton({ copy("serial", serial!!) }) { Text("نسخ") }
            }
            Text("كلمة سر الربط", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (secret != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmt(secret!!), Modifier.weight(1f), fontSize = 18.sp, fontFamily = FontFamily.Monospace)
                    TextButton({ copy("secret", secret!!) }) { Text("نسخ") }
                }
                Text("⚠ تظهر هذه الكلمة الآن فقط ولا تُحفظ بصيغة مقروءة. انسخها واحفظها، ولو ضاعت أنشئ كلمة جديدة.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            } else {
                Text(if (serial == null) "اضغط الزر لإنشاء رقمك وكلمة السر." else "••••-••••-••••-••••  (مخفية)", fontSize = 16.sp, fontFamily = FontFamily.Monospace)
            }
            if (info.isNotBlank()) Text(info, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let { Text("⚠ $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
            Button({ if (serial == null) rotate() else confirm = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (serial == null) "إنشاء الرقم وكلمة السر" else "إنشاء كلمة سر جديدة")
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Text("لا تشارك كلمة السر مع أحد: من يملك الرقم وكلمتها يدخل حسابك. تجديدها يُبطل القديمة فوراً.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("كلمة سر جديدة؟") },
        text = { Text("ستتوقف كلمة السر الحالية عن العمل. من يريد الدخول من الموقع سيحتاج الجديدة.") },
        confirmButton = { TextButton({ confirm = false; rotate() }) { Text("تجديد") } },
        dismissButton = { TextButton({ confirm = false }) { Text("إلغاء") } },
    )
}
