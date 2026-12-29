package ai.aivision.app

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Night = Color(0xFF07111F)
private val Panel = Color(0xFF102238)
private val Accent = Color(0xFF35B9FF)
private val Aqua = Color(0xFF39E0D0)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AiVisionApp() }
    }
}

@Composable
private fun AiVisionApp() {
    var prompt by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("OpenAI") }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var notice by remember { mutableStateOf("برای شروع، ارائه‌دهنده را انتخاب و یک تصویر یا فایل اضافه کنید.") }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        selectedUri = uri
        notice = if (uri == null) "انتخاب فایل لغو شد." else "فایل انتخاب شد؛ اتصال مدل برای تحلیل هنوز راه‌اندازی نشده است."
    }
    val fileName = remember(selectedUri) {
        selectedUri?.let { uri ->
            var name = uri.lastPathSegment ?: "فایل انتخاب‌شده"
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) name = cursor.getString(0) ?: name
                }
            }
            name
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(colorScheme = darkColorScheme(primary = Accent, secondary = Aqua, background = Night, surface = Panel)) {
            Surface(Modifier.fillMaxSize(), color = Night) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).background(Panel, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                            Text("AI", color = Aqua, fontSize = 20.sp, fontWeight = FontWeight.Black)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("AiVision", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text("دستیار هوشمند چندوجهی", color = Aqua, fontSize = 12.sp)
                        }
                    }

                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("انتخاب ارائه‌دهنده هوش مصنوعی", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(provider, color = Color.White)
                                }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    listOf("OpenAI", "Google AI", "Anthropic", "Qwen", "OpenRouter").forEach { item ->
                                        DropdownMenuItem(text = { Text(item) }, onClick = {
                                            provider = item
                                            expanded = false
                                            notice = "ارائه‌دهنده $item انتخاب شد. انتخاب مدل نیز به‌صورت دستی انجام خواهد شد."
                                        })
                                    }
                                }
                            }
                            Text("انتخاب ارائه‌دهنده دستی است؛ هنوز هیچ درخواست واقعی به سرویس هوش مصنوعی ارسال نمی‌شود.", color = Aqua, fontSize = 12.sp)
                        }
                    }

                    Text("تحلیل تصویر و فایل", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("یک تصویر یا فایل از گوشی انتخاب کنید.", color = Color.White)
                            OutlinedButton(onClick = { picker.launch("*/*") }, modifier = Modifier.fillMaxWidth()) {
                                Text("انتخاب تصویر یا فایل")
                            }
                            if (fileName != null) {
                                Text("فایل انتخاب‌شده: $fileName", color = Aqua, fontSize = 13.sp)
                                TextButton(onClick = { selectedUri = null; notice = "فایل پیوست حذف شد." }) {
                                    Text("حذف پیوست")
                                }
                            }
                        }
                    }

                    Text("پیام شما", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                        placeholder = { Text("درباره تصویر یا موضوع موردنظر بنویسید...") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = Accent, unfocusedBorderColor = Color(0xFF456078)
                        )
                    )
                    Button(
                        onClick = { notice = "رابط آماده دریافت پیام است؛ برای پاسخ‌گویی باید اتصال امن API و سرویس مدل پیاده‌سازی شود." },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = prompt.isNotBlank() || selectedUri != null
                    ) {
                        Text("آماده‌سازی درخواست")
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                        Text(notice, Modifier.fillMaxWidth().padding(14.dp), color = Aqua, fontSize = 13.sp)
                    }
                    Text("نسخه توسعه‌ای • اتصال مدل، دوربین زنده و مکالمه صوتی در مراحل بعدی اضافه می‌شوند.", color = Color(0xFF9BAFC2), fontSize = 11.sp)
                }
            }
        }
    }
}
