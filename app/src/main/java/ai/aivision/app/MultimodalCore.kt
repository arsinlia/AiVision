package ai.aivision.app

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ChatTurn(val role: String, val content: String)
internal data class FilePayload(val name: String, val text: String, val images: List<String>, val summary: String)

internal suspend fun sendMultimodalChat(
    provider: ProviderConfig, model: String, prompt: String,
    images: List<String> = emptyList(), history: List<ChatTurn> = emptyList()
): String = withContext(Dispatchers.IO) {
    require(provider.baseUrl.startsWith("https://")) { "ارسال API Key فقط از طریق HTTPS مجاز است." }
    val connection = (URL("${provider.baseUrl.trimEnd('/')}/chat/completions").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; doOutput = true; connectTimeout = 25000; readTimeout = 90000
        setRequestProperty("Content-Type", "application/json")
        if (provider.apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer ${provider.apiKey}")
    }
    try {
        val messages = JSONArray()
        history.forEach { turn -> messages.put(JSONObject().put("role", turn.role).put("content", turn.content)) }
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        images.forEach { image -> content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", image).put("detail", "high"))) }
        val userContent: Any = if (images.isEmpty()) prompt else content
        messages.put(JSONObject().put("role", "user").put("content", userContent))
        val payload = JSONObject().put("model", model).put("messages", messages)
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val body = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("خطای مدل ($code): ${body.take(500)}")
        val message = JSONObject(body).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: throw IllegalStateException("پاسخ مدل قابل‌خواندن نیست.")
        val value = message.opt("content")
        when (value) {
            is String -> value.takeIf { it.isNotBlank() } ?: "پاسخ متنی از مدل دریافت نشد."
            is JSONArray -> (0 until value.length()).mapNotNull { i -> value.optJSONObject(i)?.optString("text") }.filter { it.isNotBlank() }.joinToString("\n")
            else -> "مدل پاسخ متنی قابل‌نمایشی برنگرداند."
        }
    } finally { connection.disconnect() }
}

internal suspend fun readSelectedFile(context: Context, uri: Uri): FilePayload = withContext(Dispatchers.IO) {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else "فایل انتخاب‌شده"
    } ?: "فایل انتخاب‌شده"
    val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
    val ext = name.substringAfterLast('.', "").lowercase()
    if (mime.startsWith("image/") || ext in listOf("jpg", "jpeg", "png", "webp", "bmp")) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("خواندن تصویر ناموفق بود.")
        require(bytes.size <= 12 * 1024 * 1024) { "حجم تصویر بیش از ۱۲ مگابایت است." }
        val type = if (mime.startsWith("image/")) mime else "image/jpeg"
        return@withContext FilePayload(name, "", listOf("data:$type;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}"), "تصویر آماده ارسال به مدل بینایی است.")
    }
    if (mime == "application/pdf" || ext == "pdf") {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("بازکردن PDF ناموفق بود.")
        val images = mutableListOf<String>()
        PdfRenderer(pfd).use { renderer ->
            require(renderer.pageCount > 0) { "فایل PDF صفحه‌ای ندارد." }
            val count = minOf(renderer.pageCount, 6)
            for (i in 0 until count) {
                renderer.openPage(i).use { page ->
                    val width = 1200
                    val height = (width.toFloat() * page.height / page.width).toInt().coerceIn(400, 2200)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val output = java.io.ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output); bitmap.recycle()
                    images.add("data:image/jpeg;base64,${Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)}")
                }
            }
        }
        pfd.close()
        return@withContext FilePayload(name, "", images, "${images.size} صفحه نخست PDF به‌صورت تصویر برای مدل بینایی آماده شده است.")
    }
    if (ext == "docx" || mime.contains("wordprocessingml")) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("خواندن فایل ناموفق بود.")
        val xml = ZipInputStream(bytes.inputStream()).use { zip ->
            var found = ""; var entry = zip.nextEntry
            while (entry != null) { if (entry.name == "word/document.xml") { found = zip.readBytes().toString(Charsets.UTF_8); break }; entry = zip.nextEntry }
            found
        }
        require(xml.isNotBlank()) { "متن اصلی فایل Word پیدا نشد." }
        val text = xml.replace(Regex("</w:p>"), "\n").replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        return@withContext FilePayload(name, text.take(180000), emptyList(), "متن فایل Word استخراج شد.")
    }
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("خواندن فایل ناموفق بود.")
    require(bytes.size <= 2 * 1024 * 1024) { "این نوع فایل بیش از ۲ مگابایت است؛ فعلاً فایل متنی، تصویر، PDF و Word پشتیبانی می‌شود." }
    val text = bytes.toString(Charsets.UTF_8).trim()
    require(text.isNotBlank() && text.none { it == '\u0000' }) { "قالب این فایل پشتیبانی نمی‌شود. فایل متنی، CSV، JSON، XML، Markdown، تصویر، PDF یا DOCX انتخاب کنید." }
    FilePayload(name, text.take(180000), emptyList(), "محتوای متنی فایل استخراج شد.")
}
