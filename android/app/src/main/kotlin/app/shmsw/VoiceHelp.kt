package app.shmsw

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Which ways of turning speech into text this phone can use right now. */
object SpeechOptions {
    fun systemDictation(ctx: Context) =
        SpeechRecognizer.isRecognitionAvailable(ctx) || Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(ctx.packageManager) != null
    fun available(ctx: Context) = Prefs.voiceMode == 0 || LocalModels.usable(ctx) || systemDictation(ctx)
}

/** Shown instead of a dead-end error when the phone has no speech recogniser: says what to do. */
@Composable
fun VoiceHelpDialog(vm: ChatViewModel) {
    if (!vm.voiceHelp) return
    val ctx = LocalContext.current
    fun open(u: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    AlertDialog(
        onDismissRequest = { vm.voiceHelp = false },
        title = { Text("هاتفك بلا خدمة تعرّف على الكلام") },
        text = {
            Column {
                Text("التطبيق يستعمل خدمة الكلام الموجودة في هاتفك. لم أجد واحدة. عندك خياران:", fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Text("١) ثبّت خدمة الكلام من جوجل (أو أي خدمة تعرّف صوتي يوفّرها هاتفك)، ثم ارجع.", fontSize = 14.sp)
                OutlinedButton({ open("market://details?id=com.google.android.googlequicksearchbox"); vm.voiceHelp = false }, Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("فتح تطبيق Google في المتجر") }
                Spacer(Modifier.height(10.dp))
                Text("٢) أو فعّل الوضع التلقائي: يحوّل التطبيق صوتك عبر الخادم (يحتاج إنترنت، ويضيفه المشرف باسم stt). وفي الإعدادات › الصوت تقدر تنزّل نموذجاً يعمل بدون إنترنت.", fontSize = 14.sp)
                OutlinedButton({ Prefs.putVoiceMode(0); vm.voiceHelp = false }, Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("تفعيل الوضع التلقائي") }
                Spacer(Modifier.height(10.dp))
                Text("وتقدر دائماً تكتب رسالتك.", fontSize = 14.sp)
            }
        },
        confirmButton = { TextButton({ vm.voiceHelp = false }) { Text("إغلاق") } },
    )
}

/** Shown when the phone has no text-to-speech engine: install a free one, or let the server speak. */
@Composable
fun TtsHelpDialog() {
    if (!Speaker.noEngine) return
    val ctx = LocalContext.current
    fun open(u: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    AlertDialog(
        onDismissRequest = { Speaker.noEngine = false },
        title = { Text("لا يوجد محرك نطق على هاتفك") },
        text = {
            Column {
                Text("لكي يتكلم المساعد يلزم محرك نطق. عندك بدائل:", fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Text("١) ثبّت محرك النطق الذي يوفّره هاتفك:", fontSize = 14.sp)
                OutlinedButton({ open("market://details?id=com.google.android.tts"); Speaker.noEngine = false }, Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("خدمات الكلام من جوجل") }
                Spacer(Modifier.height(10.dp))
                Text("٢) أو فعّل الوضع التلقائي: النطق عبر الخادم (يحتاج إنترنت، ويضيفه المشرف باسم tts).", fontSize = 14.sp)
                Button({ Prefs.putVoiceMode(0); Speaker.noEngine = false }, Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("تفعيل الوضع التلقائي") }
            }
        },
        confirmButton = { TextButton({ Speaker.noEngine = false }) { Text("إغلاق") } },
    )
}
