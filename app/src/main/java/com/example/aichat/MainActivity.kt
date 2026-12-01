package com.example.aichat

import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { ChatScreen() } }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFF7FBFA8), background = Color(0xFF141413), surface = Color(0xFF1F1F1D),
        secondaryContainer = Color(0xFF25332E), onBackground = Color(0xFFECEBE6), onSurface = Color(0xFFECEBE6)
    ) else lightColorScheme(
        primary = Color(0xFF2F5D50), background = Color(0xFFF6F5F2), surface = Color.White,
        secondaryContainer = Color(0xFFE3ECE8), onBackground = Color(0xFF1D1D1B), onSurface = Color(0xFF1D1D1B)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen() {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    var cfg by remember { mutableStateOf(store.load()) }
    val msgs = remember { mutableStateListOf<Msg>() }
    var input by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Img?>(null) }
    var web by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            pending = withContext(Dispatchers.IO) { Store.readImage(ctx, uri) }
        }
    }

    LaunchedEffect(msgs.size, loading) {
        val n = msgs.size + if (loading) 1 else 0
        if (n > 0) list.animateScrollToItem(n - 1)
    }

    fun send() {
        val t = input.trim()
        if ((t.isEmpty() && pending == null) || loading) return
        if (cfg.key.isBlank()) { showSettings = true; return }
        msgs.add(Msg("user", t.ifEmpty { "এই ডিজাইনটি হুবহু বানাও" }, pending))
        input = ""; pending = null; loading = true
        val snapshot = msgs.toList()
        scope.launch {
            try {
                msgs.add(Msg("assistant", Api.chat(cfg, snapshot, web)))
            } catch (e: Exception) {
                msgs.add(Msg("assistant", "ত্রুটি: ${e.message}", isError = true))
            }
            loading = false
        }
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("AI Chat") },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    TextButton(onClick = { msgs.clear() }) { Text("নতুন") }
                    TextButton(onClick = { showSettings = true }) { Text("সেটিংস") }
                }
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = web, onCheckedChange = { web = it })
                    Text("ওয়েব সার্চ", fontSize = 14.sp)
                    Spacer(Modifier.width(12.dp))
                    pending?.let { p ->
                        val bmp = remember(p.b64) {
                            val b = Base64.decode(p.b64, Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(b, 0, b.size)
                        }
                        if (bmp != null) Image(
                            bmp.asImageBitmap(), null,
                            Modifier.height(40.dp).clip(RoundedCornerShape(6.dp)),
                            contentScale = ContentScale.Fit
                        )
                        TextButton(onClick = { pending = null }) { Text("✕") }
                    }
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    TextButton(onClick = { pick.launch("image/*") }) { Text("ছবি") }
                    OutlinedTextField(
                        value = input, onValueChange = { input = it },
                        modifier = Modifier.weight(1f), maxLines = 6,
                        placeholder = { Text("মেসেজ লিখুন") },
                        shape = RoundedCornerShape(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { send() }, enabled = !loading) { Text("পাঠান") }
                }
            }
        }
    ) { pad ->
        LazyColumn(
            state = list,
            modifier = Modifier.padding(pad).fillMaxSize().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (msgs.isEmpty()) item {
                Text(
                    "সেটিংসে প্রোভাইডার ও API key দিন। কোড লিখতে বলুন, অথবা স্ক্রিনশট দিয়ে বলুন “এই ডিজাইন হুবহু বানাও”।",
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                )
            }
            items(msgs) { Bubble(it) }
            if (loading) item { Text("ভাবছি…", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)) }
        }
    }

    if (showSettings) SettingsDialog(
        cfg = cfg,
        onSave = { cfg = it; store.save(it); showSettings = false },
        onDismiss = { showSettings = false }
    )
}

@Composable
fun Bubble(m: Msg) {
    if (m.role == "user") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(12.dp)) {
                    m.img?.let {
                        val bmp = remember(it.b64) {
                            val b = Base64.decode(it.b64, Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(b, 0, b.size)
                        }
                        if (bmp != null) {
                            Image(
                                bmp.asImageBitmap(), null,
                                Modifier.height(120.dp).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Fit
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    Text(m.text)
                }
            }
        }
    } else {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                m.text.split("```").forEachIndexed { i, p ->
                    if (i % 2 == 1) CodeBlock(p.substringAfter("\n", p).trimEnd())
                    else if (p.isNotBlank()) Text(
                        p.trim(),
                        color = if (m.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }
    }
}

@Composable
fun CodeBlock(code: String) {
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E1F1D)).padding(10.dp)
    ) {
        TextButton(
            onClick = { clip.setText(AnnotatedString(code)); copied = true },
            modifier = Modifier.align(Alignment.End)
        ) { Text(if (copied) "কপি হয়েছে" else "কপি", color = Color.White) }
        Text(
            code, color = Color(0xFFE8E6DF), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            modifier = Modifier.horizontalScroll(rememberScrollState())
        )
    }
}

@Composable
fun SettingsDialog(cfg: Cfg, onSave: (Cfg) -> Unit, onDismiss: () -> Unit) {
    var c by remember { mutableStateOf(cfg) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("সেটিংস") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Api.PROVIDERS.forEach { (id, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = c.provider == id, onClick = { c = c.copy(provider = id) })
                        Text(name)
                    }
                }
                OutlinedTextField(
                    c.key, { c = c.copy(key = it) }, label = { Text("API Key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation()
                )
                OutlinedTextField(
                    c.model, { c = c.copy(model = it) }, label = { Text("মডেল") },
                    placeholder = { Text(Api.DEF[c.provider] ?: "") }, singleLine = true
                )
                if (c.provider == "custom") OutlinedTextField(
                    c.baseUrl, { c = c.copy(baseUrl = it) },
                    label = { Text("Base URL") }, placeholder = { Text("https://api.example.com/v1") },
                    singleLine = true
                )
                OutlinedTextField(
                    c.system, { c = c.copy(system = it) }, label = { Text("সিস্টেম প্রম্পট (ঐচ্ছিক)") }
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(c) }) { Text("সেভ") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("বন্ধ") } }
    )
}
