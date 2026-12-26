package com.bestiati.app

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.view.*
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class ChatMsg(val text: String, val isUser: Boolean, val image: Bitmap? = null)

object GigiState {
    var isSpeaking: Boolean = false
}

class MainActivity : ComponentActivity() {
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ar")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { GigiState.isSpeaking = true }
                    override fun onDone(utteranceId: String?) { GigiState.isSpeaking = false }
                    @Deprecated("Deprecated")
                    override fun onError(utteranceId: String?) { GigiState.isSpeaking = false }
                })
            }
        }
        setContent {
            GigiAppScreen(onSpeak = { text ->
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "gigi_utterance")
            })
        }
    }

    override fun onDestroy() {
        GigiState.isSpeaking = false
        tts?.shutdown()
        super.onDestroy()
    }
}
fun removeWhiteBackground(src: Bitmap): Bitmap {
    val w = src.width
    val h = src.height
    val out = src.copy(Bitmap.Config.ARGB_8888, true)
    val pixels = IntArray(w * h)
    out.getPixels(pixels, 0, w, 0, 0, w, h)
    val bg = pixels[0]
    if (android.graphics.Color.red(bg) > 215 && android.graphics.Color.green(bg) > 215 && android.graphics.Color.blue(bg) > 215) {
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = android.graphics.Color.red(c)
            val g = android.graphics.Color.green(c)
            val b = android.graphics.Color.blue(c)
            if (r > 225 && g > 225 && b > 225 && abs(r - g) < 18 && abs(g - b) < 18) {
                pixels[i] = android.graphics.Color.TRANSPARENT
            }
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)
    }
    return out
}

@Composable
fun GigiAppScreen(onSpeak: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("gigi_prefs", Context.MODE_PRIVATE) }
    var apiKey by remember { mutableStateOf(prefs.getString("api_key", "") ?: "") }
    var ghToken by remember { mutableStateOf(prefs.getString("gh_token", "") ?: "") }
    var ghRepo by remember { mutableStateOf(prefs.getString("gh_repo", "mahmoudbessais777-lab/") ?: "mahmoudbessais777-lab/") }
    var showSettings by remember { mutableStateOf(apiKey.isEmpty()) }
    var inputText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var avatarTick by remember { mutableStateOf(0) }
    var isFloating by remember { mutableStateOf(false) }
    var pendingImage by remember { mutableStateOf<Bitmap?>(null) }

    val messages = remember {
        mutableStateListOf(
            ChatMsg("أهلاً بك! أنا GIGI AI:\n• اسأل أي شيء وسأبحث في مواقع الويب مباشرة.\n• اكتب (مجسم: وصف الشكل) لتوليد مجسم 3D بالذكاء الاصطناعي.\n• اكتب (طور: التعديل) لتحديث التطبيق تلقائياً.", false)
        )
    }
    val avatarBitmap = remember(avatarTick) {
        val file = File(context.filesDir, "gigi_avatar.png")
        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    fun applyAvatarBitmap(rawBmp: Bitmap) {
        val cleanBmp = removeWhiteBackground(rawBmp)
        FileOutputStream(File(context.filesDir, "gigi_avatar.png")).use { out ->
            cleanBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        avatarTick++
        if (isFloating) {
            context.stopService(Intent(context, FloatingGigiService::class.java))
            val svc = Intent(context, FloatingGigiService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(svc)
            else context.startService(svc)
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            context.contentResolver.openInputStream(it)?.use { input ->
                applyAvatarBitmap(BitmapFactory.decodeStream(input))
            }
        }
    }

    val chatImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            context.contentResolver.openInputStream(it)?.use { input ->
                pendingImage = BitmapFactory.decodeStream(input)
            }
        }
    }

    val scope = rememberCoroutineScope()
    fun sendPrompt(prompt: String) {
        if ((prompt.isNotEmpty() || pendingImage != null) && !isLoading) {
            val attachedImg = pendingImage
            pendingImage = null
            messages.add(ChatMsg(if (prompt.isEmpty()) "تحليل الصورة المرفقة" else prompt, true, attachedImg))
            isLoading = true
            scope.launch {
                val key = apiKey.trim()
                if (prompt.startsWith("مجسم:") || prompt.startsWith("صورة:")) {
                    val desc = prompt.substringAfter(":").trim()
                    val result = withContext(Dispatchers.IO) { generateAiAvatar(key, desc) }
                    if (result.first != null) {
                        applyAvatarBitmap(result.first!!)
                        val msg = "تم توليد المجسم الجديد وتفريغ خلفيته بنجاح! اضغط (مجسم 3D) لعرضه على الشاشة."
                        messages.add(ChatMsg(msg, false, result.first))
                        onSpeak(msg)
                    } else {
                        messages.add(ChatMsg(result.second, false))
                    }
                } else if (prompt.startsWith("طور:") || prompt.startsWith("عدل:")) {
                    val reply = withContext(Dispatchers.IO) {
                        selfUpgradeOnGithub(key, ghToken.trim(), ghRepo.trim(), prompt)
                    }
                    messages.add(ChatMsg(reply, false))
                    onSpeak(reply)
                } else {
                    val reply = withContext(Dispatchers.IO) {
                        askGeminiSmart(key, prompt.ifEmpty { "اشرح هذه الصورة بالتفصيل" }, attachedImg)
                    }
                    messages.add(ChatMsg(reply, false))
                    onSpeak(reply)
                }
                isLoading = false
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) sendPrompt(spoken)
        }
    }
    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-TN")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدث الآن مع GIGI...")
            }
            try { voiceLauncher.launch(intent) } catch (_: Exception) {}
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0D1117), Color(0xFF161B22))))
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF7F5AF0), Color(0xFF2CB67D))))
                            .border(2.dp, Color(0xFF7F5AF0), CircleShape)
                            .clickable { avatarPicker.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        if (avatarBitmap != null) {
                            Image(
                                bitmap = avatarBitmap.asImageBitmap(),
                                contentDescription = "GIGI",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text("GIGI", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("GIGI AI", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                        Text("ويب • صور • مجسم 3D", color = Color(0xFF94A1B2), fontSize = 10.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            if (isFloating) {
                                context.stopService(Intent(context, FloatingGigiService::class.java))
                                isFloating = false
                            } else if (!Settings.canDrawOverlays(context)) {
                                context.startActivity(Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ))
                            } else {
                                val svc = Intent(context, FloatingGigiService::class.java)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(svc)
                                else context.startService(svc)
                                isFloating = true
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isFloating) Color(0xFFE53170) else Color(0xFF7F5AF0)
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(if (isFloating) "إيقاف العائم" else "مجسم 3D", fontSize = 12.sp, color = Color.White)
                    }

                    OutlinedButton(
                        onClick = { showSettings = !showSettings },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("الإعدادات", fontSize = 12.sp, color = Color.White)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (showSettings) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1F242D)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("إعدادات الذكاء الاصطناعي و GitHub", color = Color.White, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("Gemini API Key", color = Color.Gray, fontSize = 11.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                        )
                        OutlinedTextField(
                            value = ghToken,
                            onValueChange = { ghToken = it },
                            label = { Text("GitHub Token (للتطوير الذاتي)", color = Color.Gray, fontSize = 11.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                        )
                        OutlinedTextField(
                            value = ghRepo,
                            onValueChange = { ghRepo = it },
                            label = { Text("المستودع (user/repo)", color = Color.Gray, fontSize = 11.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    prefs.edit()
                                        .putString("api_key", apiKey.trim())
                                        .putString("gh_token", ghToken.trim())
                                        .putString("gh_repo", ghRepo.trim())
                                        .apply()
                                    showSettings = false
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2CB67D))
                            ) {
                                Text("حفظ الكل", color = Color.White)
                            }
                            TextButton(onClick = {
                                apiKey = ""
                                ghToken = ""
                                prefs.edit().clear().apply()
                            }) {
                                Text("مسح", color = Color(0xFFE53170))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages) { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (msg.isUser) Color(0xFF7F5AF0) else Color(0xFF242933)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.widthIn(max = 295.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                msg.image?.let { bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = null,
                                        modifier = Modifier.height(140.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)),
                                        contentScale = ContentScale.Fit
                                    )
                                    Spacer(Modifier.height(6.dp))
                                }
                                Text(msg.text, color = Color.White, fontSize = 15.sp)
                                if (!msg.isUser) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "🔊 استمع",
                                        color = Color(0xFF2CB67D),
                                        fontSize = 12.sp,
                                        modifier = Modifier.clickable { onSpeak(msg.text) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (pendingImage != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🖼️ صورة جاهزة للإرسال", color = Color(0xFF2CB67D), fontSize = 12.sp)
                    Spacer(Modifier.width(8.dp))
                    Text("✕ إلغاء", color = Color(0xFFE53170), fontSize = 12.sp, modifier = Modifier.clickable { pendingImage = null })
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53170)),
                    contentPadding = PaddingValues(10.dp)
                ) {
                    Text("🎤", fontSize = 16.sp)
                }
                Spacer(Modifier.width(4.dp))
                Button(
                    onClick = { chatImagePicker.launch("image/*") },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                    contentPadding = PaddingValues(10.dp)
                ) {
                    Text("📷", fontSize = 16.sp)
                }
                Spacer(Modifier.width(4.dp))
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("اسأل أو (مجسم: ...)", color = Color.Gray, fontSize = 13.sp) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                )
                Spacer(Modifier.width(4.dp))
                Button(
                    onClick = {
                        val p = inputText.trim()
                        inputText = ""
                        sendPrompt(p)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2CB67D))
                ) {
                    Text(if (isLoading) "..." else "إرسال", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}
class FloatingGigiService : Service() {
    private var windowManager: WindowManager? = null
    private var floatingContainer: FrameLayout? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val metrics = resources.displayMetrics
        val boxWidth = (metrics.widthPixels * 0.42).toInt()
        val boxHeight = (metrics.heightPixels * 0.36).toInt()

        val container = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            cameraDistance = 9000 * metrics.density
        }

        val imageView = ImageView(this).apply {
            val avatarFile = File(filesDir, "gigi_avatar.png")
            if (avatarFile.exists()) {
                setImageBitmap(BitmapFactory.decodeFile(avatarFile.absolutePath))
            } else {
                setImageResource(android.R.drawable.sym_def_app_icon)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        container.addView(imageView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        ObjectAnimator.ofPropertyValuesHolder(
            imageView,
            PropertyValuesHolder.ofFloat(View.ROTATION_Y, -12f, 12f),
            PropertyValuesHolder.ofFloat(View.ROTATION_X, -4f, 4f),
            PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -14f, 14f),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.04f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1.04f)
        ).apply {
            duration = 2600
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            boxWidth, boxHeight,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 200
        }

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val launchIntent = Intent(this@FloatingGigiService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(launchIntent)
                return true
            }
        })

        container.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                gestureDetector.onTouchEvent(event)
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY
                        params.x = initialX + dx.toInt()
                        params.y = initialY + dy.toInt()
                        imageView.rotationY = (dx / 12f).coerceIn(-25f, 25f)
                        imageView.rotationX = (-dy / 12f).coerceIn(-25f, 25f)
                        windowManager?.updateViewLayout(container, params)
                        return true
                    }
                }
                return false
            }
        })

        floatingContainer = container
        windowManager?.addView(container, params)
    }

    private fun startForegroundNotification() {
        val channelId = "gigi_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "GIGI 3D Floating", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("GIGI 3D نشطة على الشاشة")
                .setContentText("انقر مرتين على المجسم لفتح المحادثة")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("GIGI 3D")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .build()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    override fun onDestroy() {
        floatingContainer?.let { windowManager?.removeView(it) }
        super.onDestroy()
    }
}
private fun generateAiAvatar(key: String, prompt: String): Pair<Bitmap?, String> {
    return try {
        val client = OkHttpClient()
        val desc = prompt.removePrefix("مجسم:").trim()
        val encoded = java.net.URLEncoder.encode(
            "3d cute character avatar full body standing isolated on pure solid white background, $desc",
            "UTF-8"
        )
        val url = listOf("https://", "image.pollinations", ".ai/prompt/", encoded, "?width=512&height=768&nologo=true").joinToString("")
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return Pair(null, "تعذر توليد المجسم (${res.code}).")
            val bytes = res.body?.bytes() ?: return Pair(null, "لم تصل صورة.")
            val rawBmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return Pair(null, "صيغة الصورة غير مدعومة.")
            val cleanBmp = removeWhiteBackground(rawBmp)
            Pair(cleanBmp, "تم توليد مجسمك الجديد مجاناً وتفريغ خلفيته!")
        }
    } catch (e: Exception) {
        Pair(null, "خطأ في توليد المجسم: ${e.localizedMessage}")
    }
}
private fun askGeminiSmart(key: String, prompt: String, image: Bitmap? = null): String {
    if (key.isEmpty()) return "الرجاء إدخال مفتاح Gemini API من الإعدادات أولاً."
    val client = OkHttpClient()
    val baseUrl = listOf("https://", "generativelanguage", ".googleapis.com", "/v1beta/").joinToString("")

    val availableModels = mutableListOf<String>()
    try {
        val listReq = Request.Builder().url("${baseUrl}models?key=$key").get().build()
        client.newCall(listReq).execute().use { res ->
            if (res.isSuccessful) {
                val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("models")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val m = arr.getJSONObject(i)
                        val name = m.optString("name").removePrefix("models/")
                        val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                        if (methods.contains("generateContent") && (name.contains("flash") || name.contains("gemma") || name.contains("pro"))) {
                            availableModels.add(name)
                        }
                    }
                }
            }
        }
    } catch (_: Exception) {}

    if (availableModels.isEmpty()) {
        availableModels.addAll(listOf("gemini-2.5-flash", "gemini-2.0-flash-lite", "gemini-1.5-flash"))
    }
    availableModels.sortBy { if (it.contains("flash-lite")) 0 else if (it.contains("flash")) 1 else if (it.contains("gemma")) 2 else 3 }

    val partsArray = JSONArray().put(
        JSONObject().put("text", "أنت GIGI، مساعدة ذكية تتحدث باللهجة التونسية بلطف ووضوح. أجيبي بدقة: $prompt")
    )
    if (image != null) {
        val stream = java.io.ByteArrayOutputStream()
        image.compress(Bitmap.CompressFormat.PNG, 90, stream)
        val imgB64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        partsArray.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/png").put("data", imgB64)))
    }

    var lastError = ""
    for (model in availableModels) {
        try {
            val json = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", partsArray)))
            if (model.startsWith("gemini")) {
                json.put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject())))
            }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url("${baseUrl}models/$model:generateContent?key=$key").post(body).build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val reply = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                        ?.optJSONObject(0)?.optString("text")
                    if (!reply.isNullOrBlank()) return reply
                } else {
                    val errMsg = try { JSONObject(raw).optJSONObject("error")?.optString("message") ?: raw } catch (_: Exception) { raw }
                    lastError = "($model - ${response.code}): $errMsg"
                }
            }
        } catch (e: Exception) {
            lastError = "تعذر الاتصال: ${e.localizedMessage}"
        }
    }
    return lastError.ifEmpty { "لم يصل رد من النماذج المتاحة حالياً." }
}



private fun selfUpgradeOnGithub(geminiKey: String, ghToken: String, repo: String, command: String): String {
    if (geminiKey.isEmpty() || ghToken.isEmpty() || !repo.contains("/")) {
        return "للتطوير الذاتي، أدخل Gemini API Key و GitHub Token واسم المستودع (user/repo) في الإعدادات أولاً."
    }
    return try {
        val client = OkHttpClient()
        val filePath = "app/src/main/java/com/bestiati/app/MainActivity.kt"
        val ghApiUrl = listOf("https://", "api.github", ".com/repos/", repo, "/contents/", filePath).joinToString("")

        val getReq = Request.Builder()
            .url(ghApiUrl)
            .header("Authorization", "Bearer $ghToken")
            .header("Accept", "application/vnd.github+json")
            .build()

        var sha = ""
        var currentCode = ""
        client.newCall(getReq).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) return "تعذر قراءة الملف من GitHub (${res.code})."
            val obj = JSONObject(raw)
            sha = obj.getString("sha")
            val b64 = obj.getString("content").replace("\n", "")
            currentCode = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        }

        val aiPrompt = "You are an expert Android Kotlin developer. Modify this MainActivity.kt according to: '$command'. Return ONLY valid Kotlin code without markdown:\n\n$currentCode"
        val newCodeRaw = askGeminiSmart(geminiKey, aiPrompt)
        val ticks = "`".repeat(3)
        val cleanCode = newCodeRaw.removePrefix(ticks + "kotlin").removePrefix(ticks).removeSuffix(ticks).trim()
        if (!cleanCode.contains("package com.bestiati.app")) {
            return "لم يتمكن الذكاء الاصطناعي من توليد كود صالح."
        }

        val encodedNew = Base64.encodeToString(cleanCode.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val putJson = JSONObject()
            .put("message", "Self-upgrade by GIGI: $command")
            .put("content", encodedNew)
            .put("sha", sha)

        val putReq = Request.Builder()
            .url(ghApiUrl)
            .header("Authorization", "Bearer $ghToken")
            .header("Accept", "application/vnd.github+json")
            .put(putJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(putReq).execute().use { res ->
            if (res.isSuccessful) {
                "تم تحديث الكود في GitHub بنجاح! بدأ بناء النسخة الجديدة تلقائياً."
            } else {
                "فشل رفع التعديل إلى GitHub (${res.code})."
            }
        }
    } catch (e: Exception) {
        "خطأ أثناء التطوير الذاتي: ${e.localizedMessage}"
    }
}
