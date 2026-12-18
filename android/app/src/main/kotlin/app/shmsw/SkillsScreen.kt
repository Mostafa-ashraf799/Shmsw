package app.shmsw

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** المهارات: write or import instructions and call them in a chat with /name. */
@Composable
fun SkillsScreen(vm: ChatViewModel) = Page(vm, "المهارات", Screen.SETTINGS) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { UserSkills.load(ctx) }
    var editing by remember { mutableStateOf<UserSkill?>(null) }
    var creating by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<List<UserSkill>>(emptyList()) }
    var delete by remember { mutableStateOf<UserSkill?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        val found = ArrayList<UserSkill>()
        for (u in uris) {
            val name = u.lastPathSegment?.substringAfterLast('/') ?: "skill"
            val text = runCatching { ctx.contentResolver.openInputStream(u)?.use { it.readBytes().take(200_000).toByteArray().toString(Charsets.UTF_8) } }.getOrNull()
            if (text.isNullOrBlank()) { msg = "$name: تعذّرت القراءة"; continue }
            val p = UserSkills.parse(text, name)
            if (p.name.isEmpty() || p.body.isEmpty()) { msg = "$name: لا يحتوي نصاً صالحاً"; continue }
            found.add(p)
        }
        if (found.isNotEmpty()) pendingImport = found
    }

    Text("المهارة تعليمات جاهزة تستدعيها في المحادثة بكتابة / ثم اسمها، مثال: /مراجعة-كود. اكتبها بنفسك أو استورد ملفات .md/.txt (تدعم ترويسة name و description بصيغة SKILL.md).", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ creating = true }) { Text("مهارة جديدة") }
        OutlinedButton({ picker.launch(arrayOf("text/*", "application/octet-stream")) }) { Text("استيراد ملفات") }
    }
    msg?.let { Text("⚠ $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
    Spacer(Modifier.height(10.dp))
    if (UserSkills.items.isEmpty()) Text("لا توجد مهارات بعد.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    UserSkills.items.forEach { s ->
        Panel(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("/" + s.name, fontSize = 16.sp)
                    if (s.desc.isNotBlank()) Text(s.desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({ editing = s }) { Text("تعديل") }
                TextButton({ delete = s }) { Text("حذف") }
            }
        }
    }

    if (creating || editing != null) {
        val base = editing
        var name by remember(base) { mutableStateOf(base?.name ?: "") }
        var desc by remember(base) { mutableStateOf(base?.desc ?: "") }
        var body by remember(base) { mutableStateOf(base?.body ?: "") }
        var err by remember(base) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { creating = false; editing = null },
            title = { Text(if (base == null) "مهارة جديدة" else "تعديل مهارة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("الاسم (يُستدعى بـ /الاسم)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(desc, { desc = it }, label = { Text("وصف قصير") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(body, { body = it }, label = { Text("التعليمات") }, minLines = 5, maxLines = 10, modifier = Modifier.fillMaxWidth())
                    err?.let { Text("⚠ $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton({
                val e = UserSkills.save(ctx, name, desc, body, base?.name)
                if (e == null) { creating = false; editing = null } else err = e
            }) { Text("حفظ") } },
            dismissButton = { TextButton({ creating = false; editing = null }) { Text("إلغاء") } },
        )
    }

    if (pendingImport.isNotEmpty()) {
        val chosen = remember(pendingImport) { mutableStateListOf<String>().apply { addAll(pendingImport.map { it.name }) } }
        AlertDialog(
            onDismissRequest = { pendingImport = emptyList() },
            title = { Text("استيراد مهارات") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("راجع النص قبل الحفظ: سيُرسَل نص المهارة للمساعد كتعليمات عند استدعائها، فلا تستورد ملفات لا تثق بها.", fontSize = 12.sp)
                    pendingImport.forEach { p ->
                        Row(verticalAlignment = Alignment.Top) {
                            Checkbox(p.name in chosen, { on -> if (on) chosen.add(p.name) else chosen.remove(p.name) })
                            Column {
                                Text("/" + p.name, fontSize = 15.sp)
                                Text(p.body.take(300) + if (p.body.length > 300) "…" else "", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({
                var errs = ""
                pendingImport.filter { it.name in chosen }.forEach { p -> UserSkills.save(ctx, p.name, p.desc, p.body)?.let { errs += "${p.name}: $it " } }
                msg = errs.ifBlank { null }; pendingImport = emptyList()
            }) { Text("حفظ المحدد") } },
            dismissButton = { TextButton({ pendingImport = emptyList() }) { Text("إلغاء") } },
        )
    }

    delete?.let { d ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("حذف مهارة") }, text = { Text("حذف /${d.name}؟") },
            confirmButton = { TextButton({ UserSkills.remove(ctx, d.name); delete = null }) { Text("حذف") } },
            dismissButton = { TextButton({ delete = null }) { Text("إلغاء") } },
        )
    }
}
