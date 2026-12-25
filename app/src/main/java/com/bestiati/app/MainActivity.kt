package com.bestiati.app

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        setContent { BestiatiApp(onSpeak = { speak(it) }) }
    }
    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) tts?.language = Locale("ar")
    }
    private fun speak(text: String) { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "bestiati") }
    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }
}

data class ChatLine(val text: String, val fromUser: Boolean)

private fun securePrefs(context: android.content.Context) =
    EncryptedSharedPreferences.create(
        context,
        "bestiati_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

@Composable
fun BestiatiApp(onSpeak: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { securePrefs(context) }
    var apiKey by remember { mutableStateOf(prefs.getString("gemini_key", "") ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val lines = remember { mutableStateListOf(ChatLine("أهلاً! أنا بصديقتك. نجم نحكي معاك ونعاونك. أدخل مفتاح Gemini المجاني من الإعدادات للاتصال بالذكاء الاصطناعي.", false)) }
    val scope = rememberCoroutineScope()

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFFB3263E), secondary = Color(0xFF7D2635),
        background = Color(0xFFFFF8F7), surface = Color.White
    )) {
        Column(Modifier.fillMaxSize().background(Color(0xFFFFF8F7)).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("بصديقتي", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color(0xFF9D1E35))
                    Text("مساعدتك الشخصية", color = Color.DarkGray)
                }
                TextButton(onClick = { showSettings = !showSettings }) { Text("الإعدادات") }
            }
            if (showSettings) {
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("الاتصال بـ Gemini", fontWeight = FontWeight.Bold)
                        Text("استعمل مفتاح API من حسابك. الحصص المجانية تتبدّل حسب البلد والخدمة؛ لا نضمن توفرها دائماً.")
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = apiKey, onValueChange = { apiKey = it },
                            label = { Text("Gemini API Key") }, modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Row {
                            Button(onClick = {
                                prefs.edit().putString("gemini_key", apiKey.trim()).apply()
                                showSettings = false
                            }) { Text("حفظ مشفّر") }
                            TextButton(onClick = {
                                apiKey = ""; prefs.edit().remove("gemini_key").apply()
                            }) { Text("مسح المفتاح") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Card(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(18.dp)) {
                LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(lines) { line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement =
                            if (line.fromUser) Arrangement.End else Arrangement.Start) {
                            Column(Modifier.widthIn(max = 300.dp).background(
                                if (line.fromUser) Color(0xFFF7DCE2) else Color(0xFFF0EEEE),
                                RoundedCornerShape(16.dp)).padding(12.dp)) {
                                Text(line.text, color = Color(0xFF242124))
                                if (!line.fromUser) TextButton(onClick = { onSpeak(line.text) }) { Text("اسمع الرد") }
                            }
                        }
                    }
                    if (busy) item { Text("بصديقتك تفكّر...") }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = input, onValueChange = { input = it },
                    modifier = Modifier.weight(1f), placeholder = { Text("اكتب رسالتك...") })
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-TN")
                    }
                    runCatching { speechLauncher.launch(intent) }
                }) { Text("🎙") }
                Button(enabled = input.isNotBlank() && !busy, onClick = {
                    val question = input.trim()
                    input = ""
                    lines.add(ChatLine(question, true))
                    if (apiKey.isBlank()) {
                        lines.add(ChatLine("باش نجاوبك بالذكاء الاصطناعي، أضف مفتاح Gemini من الإعدادات. ما فما حتى طلب مدفوع يتعمل وحده.", false))
                    } else {
                        busy = true
                        scope.launch {
                            val answer = withContext(Dispatchers.IO) { askGemini(apiKey, question) }
                            lines.add(ChatLine(answer, false))
                            busy = false
                        }
                    }
                }) { Text("إرسال") }
            }
            Text("نسخة أولية: يلزم اتصال إنترنت ومفتاح API. راجع الأذونات قبل تفعيل أي تحكم بالجهاز.",
                style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
    }
}

private fun askGemini(key: String, prompt: String): String {
    return try {
        val client = OkHttpClient()
        val json = JSONObject().put("contents", JSONArray().put(
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                "أنتِ بصديقتي، مساعدة شخصية تتحدث بالعربية التونسية. أجيبي بوضوح وأمان. $prompt")))
        ))
        val body = json.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$key")
            .post(body).build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) "تعذّر الاتصال بالخدمة (${response.code}). تأكد من المفتاح والحصة المتاحة."
            else JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
                ?.optString("text") ?: "ما وصلنيش رد واضح. جرّب مرة أخرى."
        }
    } catch (_: Exception) {
        "صار خطأ في الاتصال. تأكد من الإنترنت وحاول من جديد."
    }
}
