package ai.aivision.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalLayoutDirection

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
    var provider by remember { mutableStateOf("انتخاب ارائه‌دهنده") }
    var notice by remember { mutableStateOf("برای شروع، ارائه‌دهنده و مدل ابری خود را انتخاب کنید.") }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(colorScheme = darkColorScheme(primary = Accent, secondary = Aqua, background = Night, surface = Panel)) {
            Surface(modifier = Modifier.fillMaxSize(), color = Night) {
                Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(46.dp).background(Panel, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                            Text("AI", color = Aqua, fontWeight = FontWeight.Black, fontSize = 20.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("AiVision", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            Text("دستیار هوش مصنوعی چندوجهی", color = Aqua, fontSize = 12.sp)
                        }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("به AiVision خوش آمدید", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text("تصویر، صدا، اسناد و گفت‌وگوی زنده در یک دستیار ابری.", color = Color(0xFFB8C8D9))
                            Text(notice, color = Aqua, fontSize = 12.sp)
                        }
                    }
                    Text("ارائه‌دهنده هوش مصنوعی", color = Color.White, fontWeight = FontWeight.SemiBold)
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(provider) }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            listOf("OpenAI", "Google AI", "Anthropic", "Qwen", "OpenRouter").forEach { item ->
                                DropdownMenuItem(text = { Text(item) }, onClick = { provider = item; expanded = false; notice = "انتخاب $item ثبت شد؛ اتصال مدل در مرحله بعد افزوده می‌شود." })
                            }
                        }
                    }
                    Text("چه کاری برایتان انجام دهم؟", color = Color.White, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, modifier = Modifier.fillMaxWidth().height(130.dp), placeholder = { Text("پیام خود را بنویسید...") })
                    Button(onClick = { notice = if (prompt.isBlank()) "ابتدا پیام خود را وارد کنید." else "رابط اولیه آماده است؛ اتصال واقعی به مدل ابری هنوز پیاده‌سازی نشده است." }, modifier = Modifier.fillMaxWidth()) { Text("ارسال پیام") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("تحلیل تصویر", "گفت‌وگوی صوتی", "اسناد").forEach { label ->
                            OutlinedButton(onClick = { notice = "$label در نقشه راه نسخه بعدی قرار دارد." }, modifier = Modifier.weight(1f)) { Text(label, fontSize = 11.sp) }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text("نسخه اولیه · پردازش ابری در مراحل بعد", color = Color(0xFF71869B), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }
    }
}
