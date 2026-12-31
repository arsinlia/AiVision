package ai.aivision.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.widget.Toast
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageProxy
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

private val Ink = Color(0xFF071321)
private val Panel = Color(0xFF10243A)
private val Panel2 = Color(0xFF17334D)
private val Cyan = Color(0xFF45D7E8)
private val Blue = Color(0xFF398BFF)
private val Mint = Color(0xFF45E0B3)
private val Muted = Color(0xFF9DB2C6)
private const val PREFS = "aivision_settings"
private const val KEY_PROVIDERS = "providers"
private const val KEY_SELECTED_PROVIDER = "selected_provider"
private const val KEY_SELECTED_MODEL = "selected_model"
private const val KEY_THEME = "theme"

internal data class ProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val models: List<String>
)

private enum class HomeMode { IDLE, CAMERA, FILES, VOICE }
private enum class Page { HOME, APP_SETTINGS, AI_SETTINGS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AiVisionApp() }
    }
}

private object KeyVault {
    private const val ALIAS = "aivision_api_key_v1"
    private fun key(): SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
    fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val packed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }
    fun decrypt(value: String): String = runCatching {
        val packed = Base64.decode(value, Base64.NO_WRAP)
        val iv = packed.copyOfRange(0, 12)
        val data = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    }.getOrDefault("")
}

private fun loadProviders(context: Context): List<ProviderConfig> = runCatching {
    val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PROVIDERS, "[]") ?: "[]"
    val array = JSONArray(raw)
    (0 until array.length()).map { i ->
        val o = array.getJSONObject(i)
        val models = o.optJSONArray("models") ?: JSONArray()
        ProviderConfig(o.getString("id"), o.getString("name"), o.getString("baseUrl"),
            KeyVault.decrypt(o.optString("keyEnc")), (0 until models.length()).map { models.getString(it) })
    }
}.getOrDefault(emptyList())

private fun saveProviders(context: Context, providers: List<ProviderConfig>) {
    val array = JSONArray()
    providers.forEach { p ->
        val models = JSONArray().also { a -> p.models.forEach { a.put(it) } }
        array.put(JSONObject().put("id", p.id).put("name", p.name).put("baseUrl", p.baseUrl)
            .put("keyEnc", KeyVault.encrypt(p.apiKey)).put("models", models))
    }
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PROVIDERS, array.toString()).apply()
}

private suspend fun fetchModels(baseUrl: String, apiKey: String): List<String> = withContext(Dispatchers.IO) {
    val base = baseUrl.trim().trimEnd('/')
    require(base.startsWith("https://")) { "برای حفاظت از API Key، Base URL باید با HTTPS شروع شود." }
    val connection = (URL("$base/models").openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 15000
        readTimeout = 20000
        setRequestProperty("Accept", "application/json")
        if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
    }
    try {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("خطای اتصال ($code): ${body.take(220)}")
        val json = JSONObject(body)
        val list = json.optJSONArray("data") ?: json.optJSONArray("models")
            ?: throw IllegalStateException("پاسخ سرویس فهرست مدل قابل‌شناسایی ندارد.")
        val models = (0 until list.length()).mapNotNull { index ->
            val item = list.optJSONObject(index)
            item?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }
                ?: item?.optString("name")?.takeIf { it.isNotBlank() && it != "null" }
        }.distinct().sorted()
        if (models.isEmpty()) throw IllegalStateException("اتصال برقرار شد، اما مدلی در فهرست سرویس پیدا نشد.")
        models
    } finally { connection.disconnect() }
}

private suspend fun sendChat(provider: ProviderConfig, model: String, prompt: String): String = withContext(Dispatchers.IO) {
    require(provider.baseUrl.startsWith("https://")) { "ارسال API Key فقط از طریق HTTPS مجاز است." }
    val connection = (URL("${provider.baseUrl.trimEnd('/')}/chat/completions").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        connectTimeout = 20000
        readTimeout = 60000
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Authorization", "Bearer ${provider.apiKey}")
    }
    try {
        val payload = JSONObject().put("model", model).put("messages", JSONArray().put(
            JSONObject().put("role", "user").put("content", prompt)))
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("خطای مدل ($code): ${body.take(240)}")
        val choices = JSONObject(body).optJSONArray("choices") ?: throw IllegalStateException("پاسخ مدل قابل‌خواندن نیست.")
        choices.optJSONObject(0)?.optJSONObject("message")?.optString("content")?.takeIf { it.isNotBlank() }
            ?: "پاسخ متنی از مدل دریافت نشد."
    } finally { connection.disconnect() }
}

@Composable
private fun AiVisionApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val providers = remember { mutableStateListOf<ProviderConfig>().apply { addAll(loadProviders(context)) } }
    var selectedProviderId by remember { mutableStateOf(prefs.getString(KEY_SELECTED_PROVIDER, "") ?: "") }
    var selectedModel by remember { mutableStateOf(prefs.getString(KEY_SELECTED_MODEL, "") ?: "") }
    var theme by remember { mutableStateOf(prefs.getString(KEY_THEME, "dark") ?: "dark") }
    var page by remember { mutableStateOf(Page.HOME) }
    var mode by remember { mutableStateOf(HomeMode.IDLE) }
    var menuExpanded by remember { mutableStateOf(false) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var fileName by remember { mutableStateOf("") }
    var voiceText by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var cameraQuestion by remember { mutableStateOf("") }
    var cameraImage by remember { mutableStateOf<String?>(null) }
    var cameraCaptureAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var fileQuestion by remember { mutableStateOf("") }
    var filePayload by remember { mutableStateOf<FilePayload?>(null) }
    val conversation = remember { mutableStateListOf<ChatTurn>() }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("یک پرووایدر و مدل را انتخاب کنید یا از منوی تنظیمات، پرووایدر جدیدی بیفزایید.") }
    val scope = rememberCoroutineScope()
    val tts = remember { TextToSpeech(context, null) }
    DisposableEffect(tts) {
        runCatching { tts.setLanguage(Locale("fa", "IR")) }
        onDispose { runCatching { tts.stop(); tts.shutdown() } }
    }
    fun submitPrompt(prompt: String, images: List<String> = emptyList(), speak: Boolean = false) {
        val p = providers.firstOrNull { it.id == selectedProviderId }
        if (p == null || selectedModel.isBlank()) { status = "ابتدا پرووایدر و مدل را از بالای صفحه انتخاب کنید."; return }
        if (prompt.isBlank()) { status = "ابتدا سؤال یا پیام خود را وارد کنید."; return }
        if (busy) return
        val prior = conversation.toList()
        conversation.add(ChatTurn("user", prompt))
        scope.launch {
            busy = true; status = "در حال ارسال درخواست به مدل $selectedModel …"
            runCatching { sendMultimodalChat(p, selectedModel, prompt, images, prior) }
                .onSuccess { result ->
                    answer = result; conversation.add(ChatTurn("assistant", result)); status = "پاسخ هوش مصنوعی دریافت شد."
                    if (speak) runCatching { tts.speak(result, TextToSpeech.QUEUE_FLUSH, null, "aivision_reply") }
                }
                .onFailure { error ->
                    if (conversation.isNotEmpty() && conversation.last().role == "user") conversation.removeAt(conversation.lastIndex)
                    status = error.message ?: "ارسال درخواست به هوش مصنوعی ناموفق بود."
                }
            busy = false
        }
    }
    val activity = context as? Activity
    var lastBackPressedAt by remember { mutableStateOf(0L) }
    BackHandler {
        when {
            menuExpanded -> menuExpanded = false
            modelMenuExpanded -> modelMenuExpanded = false
            page != Page.HOME -> page = Page.HOME
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressedAt < 2000L) {
                    activity?.finish()
                } else {
                    lastBackPressedAt = now
                    Toast.makeText(context, "برای خروج، یک بار دیگر دکمه برگشت را بزنید.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val dark = theme != "light"
    val bg = if (dark) Ink else Color(0xFFF1F6FC)
    val surface = if (dark) Panel else Color.White
    val textColor = if (dark) Color.White else Color(0xFF14283C)
    SideEffect {
        activity?.window?.let { window ->
            val systemBarGray = android.graphics.Color.rgb(128, 128, 128)
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, true)
            window.statusBarColor = systemBarGray
            window.navigationBarColor = systemBarGray
            window.decorView.setBackgroundColor(systemBarGray)
            window.decorView.systemUiVisibility = 0
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        selectedUri = uri
        filePayload = null
        fileQuestion = ""
        answer = ""
        conversation.clear()
        fileName = uri?.let { u -> runCatching {
            context.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else u.lastPathSegment
            }
        }.getOrNull() ?: u.lastPathSegment.orEmpty() }.orEmpty()
        status = if (uri == null) "انتخاب فایل لغو شد." else "فایل انتخاب شد: $fileName"
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) voiceText = listOf(voiceText, spoken).filter { it.isNotBlank() }.joinToString(" ")
    }
    var cameraGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { cameraGranted = it }

    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Cyan, secondary = Mint, background = bg, surface = surface)
        else lightColorScheme(primary = Color(0xFF087FAD), secondary = Color(0xFF008F7A), background = bg, surface = surface)) {
        Surface(Modifier.fillMaxSize().systemBarsPadding(), color = bg) {
            when (page) {
                Page.APP_SETTINGS -> AppAppearancePage(theme, { theme = it; prefs.edit().putString(KEY_THEME, it).apply() }, { page = Page.HOME }, surface, textColor)
                Page.AI_SETTINGS -> ProviderSettingsPage(providers, { updated ->
                    providers.clear(); providers.addAll(updated); saveProviders(context, updated)
                    if (updated.none { it.id == selectedProviderId }) { selectedProviderId = ""; selectedModel = "" }
                }, { page = Page.HOME }, surface, textColor)
                Page.HOME -> {
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 6.dp, bottom = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Box(modifier = Modifier
                                .size(width = 48.dp, height = 44.dp)
                                .background(surface, RoundedCornerShape(14.dp))
                                .clickable { menuExpanded = true }) {
                                Column(
                                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(Modifier.align(Alignment.End).width(23.dp).height(2.dp).background(textColor, RoundedCornerShape(2.dp)))
                                    Box(Modifier.align(Alignment.End).width(16.dp).height(2.dp).background(textColor, RoundedCornerShape(2.dp)))
                                    Box(Modifier.align(Alignment.End).width(10.dp).height(2.dp).background(textColor, RoundedCornerShape(2.dp)))
                                }
                                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                    DropdownMenuItem(text = { Text("تنظیمات اپلیکیشن") }, onClick = { menuExpanded = false; page = Page.APP_SETTINGS })
                                    DropdownMenuItem(text = { Text("تنظیمات هوش مصنوعی") }, onClick = { menuExpanded = false; page = Page.AI_SETTINGS })
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Column(horizontalAlignment = Alignment.End) {
                                Text("AiVision", color = textColor, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                                Text("دستیار هوشمند چندوجهی", color = if (dark) Cyan else Color(0xFF087FAD), fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        val active = providers.firstOrNull { it.id == selectedProviderId }
                        Box {
                            Row(Modifier.fillMaxWidth().shadow(7.dp, RoundedCornerShape(16.dp)).background(surface, RoundedCornerShape(16.dp))
                                .clickable { modelMenuExpanded = true }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("مدل فعال", color = Muted, fontSize = 12.sp)
                                Spacer(Modifier.width(10.dp))
                                Text(if (active == null || selectedModel.isBlank()) "انتخاب پرووایدر و مدل  ▾" else "${active.name}  •  $selectedModel  ▾",
                                    color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            DropdownMenu(expanded = modelMenuExpanded, onDismissRequest = { modelMenuExpanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                                providers.forEach { provider ->
                                    Text(provider.name, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontWeight = FontWeight.Bold, color = Color(0xFF087FAD), fontSize = 12.sp)
                                    provider.models.forEach { model ->
                                        DropdownMenuItem(text = { Text("   $model", fontSize = 13.sp) }, onClick = {
                                            selectedProviderId = provider.id; selectedModel = model
                                            prefs.edit().putString(KEY_SELECTED_PROVIDER, provider.id).putString(KEY_SELECTED_MODEL, model).apply()
                                            modelMenuExpanded = false; status = "مدل $model انتخاب شد."
                                        })
                                    }
                                }
                                if (providers.isEmpty()) DropdownMenuItem(text = { Text("ابتدا از تنظیمات، پرووایدر اضافه کنید.") }, onClick = { modelMenuExpanded = false; page = Page.AI_SETTINGS })
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.weight(1f).fillMaxWidth().shadow(14.dp, RoundedCornerShape(28.dp))
                            .background(Brush.linearGradient(if (dark) listOf(Panel2, Panel, Color(0xFF0B1A2A)) else listOf(Color.White, Color(0xFFE7F2FC))), RoundedCornerShape(28.dp))
                            .border(1.dp, if (dark) Color(0xFF2B506B) else Color(0xFFD2E3F2), RoundedCornerShape(28.dp)).padding(14.dp)) {
                            when (mode) {
                                HomeMode.IDLE -> {
                                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center) {
                                        Text("به AiVision خوش آمدید", color = textColor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                        Spacer(Modifier.height(8.dp))
                                        Text("برای شروع، یکی از قابلیت‌های پایین صفحه را انتخاب کنید.", color = Muted, fontSize = 13.sp)
                                    }
                                }
                                HomeMode.CAMERA -> {
                                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("دوربین زنده و پرسش از هوش مصنوعی", color = textColor, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                        if (cameraGranted) CameraPreview(Modifier.weight(1f).fillMaxWidth(),
                                            onCaptureAction = { action -> cameraCaptureAction = action },
                                            onImageCaptured = { image ->
                                                cameraImage = image
                                                val question = cameraQuestion.ifBlank { "لطفاً تصویر فعلی دوربین را با دقت بررسی کن و آنچه می‌بینی توضیح بده." }
                                                submitPrompt(question, listOf(image))
                                            })
                                        else Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                            Text("برای تحلیل تصویر زنده، دسترسی دوربین لازم است.", color = Muted)
                                            Button(onClick = { cameraPermission.launch(Manifest.permission.CAMERA) }) { Text("فعال‌سازی دوربین") }
                                        }
                                        OutlinedTextField(value = cameraQuestion, onValueChange = { cameraQuestion = it }, modifier = Modifier.fillMaxWidth(),
                                            singleLine = true, placeholder = { Text("درباره چیزی که دوربین می‌بیند سؤال کنید…") })
                                        Button(onClick = {
                                            if (providers.none { it.id == selectedProviderId } || selectedModel.isBlank()) status = "ابتدا پرووایدر و مدل را انتخاب کنید."
                                            else if (!cameraGranted) cameraPermission.launch(Manifest.permission.CAMERA)
                                            else if (cameraCaptureAction == null) status = "دوربین هنوز آماده ثبت تصویر نیست."
                                            else { status = "در حال ثبت فریم دوربین…"; cameraCaptureAction?.invoke() }
                                        }, modifier = Modifier.fillMaxWidth(), enabled = !busy && cameraGranted) { Text(if (busy) "در حال گفتگو…" else "ثبت فریم و ارسال سؤال به هوش مصنوعی") }
                                        if (answer.isNotBlank()) Text(answer, color = textColor, fontSize = 12.sp, maxLines = 4, modifier = Modifier.verticalScroll(rememberScrollState()))
                                    }
                                }
                                HomeMode.FILES -> {
                                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("گفتگو درباره فایل", color = textColor, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                        Button(onClick = { filePicker.launch("*/*") }, modifier = Modifier.fillMaxWidth()) { Text("انتخاب فایل از گوشی") }
                                        if (fileName.isNotBlank()) Text(fileName, color = if (dark) Mint else Color(0xFF087F7A), fontSize = 12.sp, maxLines = 1)
                                        if (selectedUri != null && filePayload == null) Button(onClick = {
                                            val uri = selectedUri!!; busy = true; status = "در حال خواندن و آماده‌سازی محتوای فایل…"
                                            scope.launch {
                                                runCatching { readSelectedFile(context, uri) }.onSuccess { payload ->
                                                    filePayload = payload; conversation.clear(); answer = ""
                                                    conversation.add(ChatTurn("system", "تو دستیار تحلیل فایل هستی. به زبان فارسی و فقط بر اساس محتوای فایل پاسخ بده. نام فایل: ${payload.name}. خلاصه وضعیت: ${payload.summary}. محتوای متنی فایل:\n${payload.text}"))
                                                    status = "${payload.summary} اکنون سؤال خود را درباره فایل بپرسید."
                                                }.onFailure { status = it.message ?: "خواندن فایل ناموفق بود." }
                                                busy = false
                                            }
                                        }, modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "در حال پردازش فایل…" else "خواندن فایل و شروع گفتگو") }
                                        filePayload?.let { Text(it.summary, color = Mint, fontSize = 11.sp) }
                                        OutlinedTextField(value = fileQuestion, onValueChange = { fileQuestion = it }, modifier = Modifier.fillMaxWidth(),
                                            placeholder = { Text("درباره محتوای فایل چه می‌خواهید بدانید؟") }, minLines = 2)
                                        Button(onClick = {
                                            val payload = filePayload
                                            if (payload == null) status = "ابتدا فایل را انتخاب و پردازش کنید."
                                            else { val prompt = fileQuestion.trim(); fileQuestion = ""; submitPrompt(prompt, payload.images) }
                                        }, modifier = Modifier.fillMaxWidth(), enabled = !busy && filePayload != null) { Text(if (busy) "در حال دریافت پاسخ…" else "ارسال سؤال درباره فایل") }
                                        if (answer.isNotBlank()) Text(answer, color = textColor, fontSize = 12.sp, modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()))
                                        Text("پشتیبانی: تصویر، PDF (تا ۶ صفحه نخست)، DOCX، TXT، CSV، JSON، XML و Markdown", color = Muted, fontSize = 10.sp)
                                    }
                                }
                                HomeMode.VOICE -> {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text("گفتگوی صوتی", color = textColor, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                        Text("صحبت کنید؛ گفتار به متن تبدیل و برای مدل فرستاده می‌شود و پاسخ هوش مصنوعی با صدا پخش خواهد شد.", color = Muted, fontSize = 12.sp)
                                        OutlinedButton(onClick = {
                                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
                                                putExtra(RecognizerIntent.EXTRA_PROMPT, "صحبت کنید")
                                            }
                                            runCatching { speechLauncher.launch(intent) }.onFailure { status = "سرویس تشخیص گفتار در این گوشی در دسترس نیست." }
                                        }, modifier = Modifier.fillMaxWidth()) { Text("🎙 شروع گفتار") }
                                        OutlinedTextField(value = voiceText, onValueChange = { voiceText = it }, modifier = Modifier.fillMaxWidth().weight(1f),
                                            placeholder = { Text("متن گفتار یا پیام خود را اینجا بنویسید...") }, minLines = 3)
                                        Button(onClick = {
                                            val p = providers.firstOrNull { it.id == selectedProviderId }
                                            if (p == null || selectedModel.isBlank()) status = "ابتدا پرووایدر و مدل را از بالای صفحه انتخاب کنید."
                                            else if (voiceText.isBlank()) status = "ابتدا پیام خود را وارد کنید."
                                            else scope.launch {
                                                busy = true; answer = ""
                                                val prompt = voiceText.trim()
                                                val prior = conversation.toList()
                                                conversation.add(ChatTurn("user", prompt))
                                                runCatching { sendMultimodalChat(p, selectedModel, prompt, history = prior) }
                                                    .onSuccess { answer = it; conversation.add(ChatTurn("assistant", it)); status = "پاسخ دریافت شد؛ در حال پخش صوتی پاسخ…"; runCatching { tts.speak(it, TextToSpeech.QUEUE_FLUSH, null, "aivision_voice_reply") }; voiceText = "" }
                                                    .onFailure { if (conversation.isNotEmpty() && conversation.last().role == "user") conversation.removeAt(conversation.lastIndex); status = it.message ?: "ارسال درخواست ناموفق بود." }
                                                busy = false
                                            }
                                        }, modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "در حال دریافت پاسخ…" else "ارسال به مدل انتخاب‌شده") }
                                        if (answer.isNotBlank()) Text(answer, color = textColor, fontSize = 13.sp, modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(status, color = if (dark) Cyan else Color(0xFF087F7A), fontSize = 11.sp, maxLines = 2)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            HomeButton("📷", "دوربین", mode == HomeMode.CAMERA, Modifier.weight(1f)) { mode = HomeMode.CAMERA }
                            HomeButton("▣", "انتخاب فایل", mode == HomeMode.FILES, Modifier.weight(1f)) { mode = HomeMode.FILES; filePicker.launch("*/*") }
                            HomeButton("🎙", "گفتگوی صوتی", mode == HomeMode.VOICE, Modifier.weight(1f)) { mode = HomeMode.VOICE }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeButton(icon: String, label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = if (selected) listOf(Color(0xFF087FAF), Color(0xFF164D87)) else listOf(Color(0xFF1A3652), Color(0xFF0E2035))
    Column(modifier.shadow(if (selected) 12.dp else 7.dp, RoundedCornerShape(18.dp))
        .background(Brush.linearGradient(colors), RoundedCornerShape(18.dp))
        .border(1.dp, if (selected) Cyan.copy(alpha = .8f) else Color(0xFF35536D), RoundedCornerShape(18.dp))
        .clickable(onClick = onClick).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(icon, color = Color.White, fontSize = 23.sp)
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun CameraPreview(
    modifier: Modifier = Modifier,
    onCaptureAction: ((() -> Unit)?) -> Unit,
    onImageCaptured: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val latestOnImageCaptured by rememberUpdatedState(onImageCaptured)
    val latestOnCaptureAction by rememberUpdatedState(onCaptureAction)
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    DisposableEffect(lifecycleOwner, imageCapture) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching {
                val cameraProvider = future.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                latestOnCaptureAction {
                    imageCapture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            try {
                                val buffer = image.planes[0].buffer
                                val bytes = ByteArray(buffer.remaining()); buffer.get(bytes)
                                latestOnImageCaptured("data:image/jpeg;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}")
                            } finally { image.close() }
                        }
                        override fun onError(exception: ImageCaptureException) { Toast.makeText(context, "ثبت تصویر ناموفق بود: ${exception.message}", Toast.LENGTH_LONG).show() }
                    })
                }
            }.onFailure { Toast.makeText(context, "راه‌اندازی دوربین ناموفق بود: ${it.message}", Toast.LENGTH_LONG).show() }
        }, ContextCompat.getMainExecutor(context))
        onDispose { latestOnCaptureAction(null); runCatching { future.get().unbindAll() } }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

@Composable
private fun AppAppearancePage(theme: String, onTheme: (String) -> Unit, onBack: () -> Unit, surface: Color, textColor: Color) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("‹  بازگشت", color = Cyan, modifier = Modifier.clickable(onClick = onBack))
        Text("تنظیمات اپلیکیشن", color = textColor, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("پوسته و ظاهر", color = textColor, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                listOf("dark" to "تیره", "light" to "روشن").forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().clickable { onTheme(value) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = theme == value, onClick = { onTheme(value) }); Text(label, color = textColor)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderSettingsPage(providers: List<ProviderConfig>, onProvidersChanged: (List<ProviderConfig>) -> Unit,
                                 onBack: () -> Unit, surface: Color, textColor: Color) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var modelsExpanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("پس از ذخیره، اتصال بررسی و فهرست مدل‌ها در فیلد چهارم نمایش داده می‌شود.") }
    var deleteTarget by remember { mutableStateOf<ProviderConfig?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("‹  بازگشت", color = Cyan, modifier = Modifier.clickable(onClick = onBack))
        Text("تنظیمات هوش مصنوعی", color = textColor, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (editingId == null) "افزودن پرووایدر" else "ویرایش پرووایدر", color = textColor, fontWeight = FontWeight.Bold)
                ProviderFieldRow("نام پرووایدر", name, { name = it }, "مثلاً OpenAI", textColor)
                ProviderFieldRow("Base URL", baseUrl, { baseUrl = it }, "https://api.example.com/v1", textColor)
                ProviderFieldRow("API Key", apiKey, { apiKey = it }, "کلید دسترسی", textColor, secret = true)
                Box {
                    OutlinedButton(onClick = { modelsExpanded = true }, modifier = Modifier.fillMaxWidth(), enabled = models.isNotEmpty()) {
                        Text(if (models.isEmpty()) "فهرست مدل‌ها پس از بررسی اتصال اینجا نمایش داده می‌شود" else "مشاهده ${models.size} مدل دریافت‌شده  ▾")
                    }
                    DropdownMenu(expanded = modelsExpanded, onDismissRequest = { modelsExpanded = false }, modifier = Modifier.heightIn(max = 280.dp)) {
                        models.forEach { model -> DropdownMenuItem(text = { Text(model, fontSize = 12.sp) }, onClick = { modelsExpanded = false }) }
                    }
                }
                Button(onClick = {
                    if (name.isBlank() || baseUrl.isBlank()) { message = "نام پرووایدر و Base URL را تکمیل کنید."; return@Button }
                    if (apiKey.isBlank() && editingId == null) { message = "API Key را وارد کنید."; return@Button }
                    busy = true; message = "در حال بررسی اتصال و دریافت فهرست مدل‌ها…"
                    scope.launch {
                        val result = runCatching { fetchModels(baseUrl, apiKey.ifBlank { providers.firstOrNull { it.id == editingId }?.apiKey.orEmpty() }) }
                        result.onSuccess { fetched ->
                            val id = editingId ?: UUID.randomUUID().toString()
                            val key = apiKey.ifBlank { providers.firstOrNull { it.id == editingId }?.apiKey.orEmpty() }
                            val updated = ProviderConfig(id, name.trim(), baseUrl.trim().trimEnd('/'), key, fetched)
                            onProvidersChanged(providers.filterNot { it.id == id } + updated)
                            models = fetched
                            message = "اتصال موفق بود؛ ${fetched.size} مدل دریافت شد و پرووایدر ذخیره شد."
                            name = ""; baseUrl = ""; apiKey = ""; editingId = null
                        }.onFailure { message = "ذخیره انجام نشد: ${it.message ?: "خطای نامشخص"}" }
                        busy = false
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "در حال بررسی…" else "ذخیره و بررسی اتصال") }
                Text(message, color = if (message.contains("موفق")) Mint else Muted, fontSize = 12.sp)
            }
        }
        Text("پرووایدرهای ذخیره‌شده", color = textColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (providers.isEmpty()) Text("هنوز پرووایدری ثبت نشده است.", color = Muted, fontSize = 13.sp)
        providers.forEach { provider ->
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF173A55)), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(provider.name, color = Color.White, fontWeight = FontWeight.Bold)
                        Text("${provider.models.size} مدل فعال  •  ${provider.baseUrl}", color = Color(0xFFB8D5E8), fontSize = 10.sp, maxLines = 1)
                    }
                    TextButton(onClick = {
                        name = provider.name; baseUrl = provider.baseUrl; apiKey = provider.apiKey
                        models = provider.models; editingId = provider.id; message = "اطلاعات برای ویرایش بارگذاری شد."
                    }) { Text("ویرایش", color = Cyan) }
                    TextButton(onClick = { deleteTarget = provider }) { Text("حذف", color = Color(0xFFFF9B9B)) }
                }
            }
        }
    }
    if (deleteTarget != null) AlertDialog(onDismissRequest = { deleteTarget = null },
        title = { Text("حذف پرووایدر") }, text = { Text("پرووایدر «${deleteTarget!!.name}» حذف شود؟") },
        confirmButton = { TextButton(onClick = { onProvidersChanged(providers.filterNot { it.id == deleteTarget!!.id }); deleteTarget = null }) { Text("حذف") } },
        dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("انصراف") } })
}

@Composable
private fun ProviderFieldRow(label: String, value: String, onValue: (String) -> Unit, placeholder: String,
                             textColor: Color, secret: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = textColor, fontSize = 11.sp, modifier = Modifier.width(82.dp))
        OutlinedTextField(value = value, onValueChange = onValue, modifier = Modifier.weight(1f), singleLine = true,
            placeholder = { Text(placeholder, fontSize = 11.sp) }, visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
    }
}
