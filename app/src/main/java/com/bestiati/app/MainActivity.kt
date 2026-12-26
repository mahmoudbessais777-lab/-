package com.bestiati.app

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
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
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class ChatMsg(val text: String, val isUser: Boolean)

class MainActivity : ComponentActivity() {
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) tts?.language = Locale("ar")
        }
        setContent {
            GigiAppScreen(onSpeak = { text ->
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
            })
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}

@Composable
fun GigiAppScreen(onSpeak: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("gigi_prefs", Context.MODE_PRIVATE) }
    var apiKey by remember { mutableStateOf(prefs.getString("api_key", "") ?: "") }
    var showSettings by remember { mutableStateOf(apiKey.isEmpty()) }
    var inputText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var avatarTick by remember { mutableStateOf(0) }

    val messages = remember {
        mutableStateListOf(
            ChatMsg("أهلاً بك! اختر صورتك من الدائرة بالأعلى وسأحولها لمجسم 3D عائم بربع شاشة هاتفك.", false)
        )
    }

    val avatarBitmap = remember(avatarTick) {
        val file = File(context.filesDir, "gigi_avatar.png")
        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            context.contentResolver.openInputStream(it)?.use { input ->
                val bmp = BitmapFactory.decodeStream(input)
                FileOutputStream(File(context.filesDir, "gigi_avatar.png")).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
                }
                avatarTick++
            }
        }
    }

    val scope = rememberCoroutineScope()

    fun sendPrompt(prompt: String) {
        if (prompt.isNotEmpty() && !isLoading) {
            messages.add(ChatMsg(prompt, true))
            isLoading = true
            scope.launch {
                val reply = withContext(Dispatchers.IO) {
                    askGemini(apiKey.trim(), prompt)
                }
                messages.add(ChatMsg(reply, false))
                onSpeak(reply)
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
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF7F5AF0), Color(0xFF2CB67D))))
                            .border(2.dp, Color(0xFF7F5AF0), CircleShape)
                            .clickable { imagePicker.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        if (avatarBitmap != null) {
                            Image(
                                bitmap = avatarBitmap.asImageBitmap(),
                                contentDescription = "GIGI",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text("GIGI", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("GIGI 3D", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        Text("اضغط الدائرة لاختيار صورتك", color = Color(0xFF94A1B2), fontSize = 11.sp)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (!Settings.canDrawOverlays(context)) {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                            } else {
                                val svc = Intent(context, FloatingGigiService::class.java)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    context.startForegroundService(svc)
                                } else {
                                    context.startService(svc)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F5AF0)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("مجسم 3D عائم", fontSize = 12.sp, color = Color.White)
                    }

                    OutlinedButton(
                        onClick = { showSettings = !showSettings },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("الإعدادات", fontSize = 12.sp, color = Color.White)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (showSettings) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1F242D)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("مفتاح Gemini API", color = Color.White, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    prefs.edit().putString("api_key", apiKey.trim()).apply()
                                    showSettings = false
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2CB67D))
                            ) {
                                Text("حفظ المفتاح", color = Color.White)
                            }
                            TextButton(onClick = {
                                apiKey = ""
                                prefs.edit().remove("api_key").apply()
                            }) {
                                Text("مسح", color = Color(0xFFE53170))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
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
                            modifier = Modifier.widthIn(max = 290.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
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
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53170)),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Text("🎤", fontSize = 18.sp)
                }
                Spacer(Modifier.width(6.dp))
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("احكي مع GIGI...", color = Color.Gray) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = {
                        val p = inputText.trim()
                        inputText = ""
                        sendPrompt(p)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2CB67D))
                ) {
                    Text(if (isLoading) "..." else "إرسال", color = Color.White)
                }
            }
        }
    }
}

private fun askGemini(key: String, prompt: String): String {
    if (key.isEmpty()) return "الرجاء إدخال مفتاح Gemini API من الإعدادات أولاً."
    return try {
        val client = OkHttpClient()
        val json = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put(
                    "parts", JSONArray().put(
                        JSONObject().put("text", "أنت GIGI، مساعدة ذكية تتحدث باللهجة التونسية بلطف ووضوح. أجيبي على: $prompt")
                    )
                )
            )
        )
        val endpoint = listOf(
            "https://",
            "generativelanguage",
            ".googleapis.com",
            "/v1beta/models/",
            "gemini-3.5-flash-lite:generateContent?key=",
            key
        ).joinToString("")

        val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(endpoint).post(body).build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val errMsg = try {
                    JSONObject(raw).optJSONObject("error")?.optString("message") ?: raw
                } catch (_: Exception) { raw }
                "خطأ (${response.code}): $errMsg"
            } else {
                JSONObject(raw)
                    .optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?.optJSONObject(0)?.optString("text") ?: "لم يصل رد واضح."
            }
        }
    } catch (e: Exception) {
        "تعذر الاتصال: ${e.localizedMessage}"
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
        val boxWidth = (metrics.widthPixels * 0.45).toInt()
        val boxHeight = (metrics.heightPixels * 0.25).toInt()

        val container = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(android.graphics.Color.parseColor("#CC161B22"))
                cornerRadius = 48f
                setStroke(6, android.graphics.Color.parseColor("#7F5AF0"))
            }
            clipToOutline = true
            elevation = 24f
            cameraDistance = 8000 * metrics.density
        }
        val imageView = ImageView(this).apply {
            val avatarFile = File(filesDir, "gigi_avatar.png")
            if (avatarFile.exists()) {
                setImageBitmap(BitmapFactory.decodeFile(avatarFile.absolutePath))
            } else {
                setImageResource(android.R.drawable.sym_def_app_icon)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        container.addView(imageView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        ObjectAnimator.ofPropertyValuesHolder(
            container,
            PropertyValuesHolder.ofFloat(View.ROTATION_Y, -10f, 10f),
            PropertyValuesHolder.ofFloat(View.ROTATION_X, -5f, 5f),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.97f, 1.03f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.97f, 1.03f)
        ).apply {
            duration = 2800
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
                        container.rotationY = (dx / 15f).coerceIn(-25f, 25f)
                        container.rotationX = (-dy / 15f).coerceIn(-25f, 25f)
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
                        OutlinedTextField(
                            value = ghToken,
                            onValueChange = { ghToken = it },
                            label = { Text("GitHub Token (اختياري للتطوير الذاتي)", color = Color.Gray, fontSize = 11.sp) },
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
                            modifier = Modifier.widthIn(max = 290.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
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
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53170)),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Text("🎤", fontSize = 18.sp)
                }
                Spacer(Modifier.width(6.dp))
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("احكي أو اكتب (طور: ...)", color = Color.Gray) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                )
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = {
                        val p = inputText.trim()
                        inputText = ""
                        sendPrompt(p)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2CB67D))
                ) {
                    Text(if (isLoading) "..." else "إرسال", color = Color.White)
                }
            }
        }
    }
}

private fun askGemini(key: String, prompt: String): String {
    if (key.isEmpty()) return "الرجاء إدخال مفتاح Gemini API من الإعدادات أولاً."
    return try {
        val client = OkHttpClient()
        val json = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put(
                    "parts", JSONArray().put(
                        JSONObject().put("text", "أنت GIGI، مساعدة ذكية تتحدث باللهجة التونسية بلطف ووضوح. أجيبي على: $prompt")
                    )
                )
            )
        )
        val endpoint = listOf(
            "https://", "generativelanguage", ".googleapis.com",
            "/v1beta/models/", "gemini-3.5-flash-lite:generateContent?key=", key
        ).joinToString("")

        val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(endpoint).post(body).build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val errMsg = try { JSONObject(raw).optJSONObject("error")?.optString("message") ?: raw } catch (_: Exception) { raw }
                "خطأ (${response.code}): $errMsg"
            } else {
                JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?.optJSONObject(0)?.optString("text") ?: "لم يصل رد واضح."
            }
        }
    } catch (e: Exception) {
        "تعذر الاتصال: ${e.localizedMessage}"
    }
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
            .header("Authorization", "Bearer \$ghToken")
            .header("Accept", "application/vnd.github+json")
            .build()

        var sha = ""
        var currentCode = ""
        client.newCall(getReq).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) return "تعذر قراءة الملف من GitHub (\${res.code}): تأكد من Token واسم المستودع."
            val obj = JSONObject(raw)
            sha = obj.getString("sha")
            val b64 = obj.getString("content").replace("\n", "")
            currentCode = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        }

        val aiPrompt = "You are an expert Android Kotlin developer. Modify the following MainActivity.kt according to this request: '\$command'. Return ONLY the complete valid Kotlin code without markdown code fences or explanations:\n\n\$currentCode"
        val newCodeRaw = askGemini(geminiKey, aiPrompt)
        val cleanCode = newCodeRaw.removePrefix("```kotlin").removePrefix("```").removeSuffix("```").trim()
        if (!cleanCode.contains("package com.bestiati.app")) {
            return "لم يتمكن الذكاء الاصطناعي من توليد كود صالح: $cleanCode"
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
                "تم تحديث الكود في GitHub بنجاح! بدأ GitHub Actions الآن ببناء نسخة APK جديدة تلقائياً."
            } else {
                "فشل رفع التعديل إلى GitHub (${res.code})."
            }
        }
    } catch (e: Exception) {
        "خطأ أثناء التطوير الذاتي: ${e.localizedMessage}"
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
