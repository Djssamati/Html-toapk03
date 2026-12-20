package com.htmlapk.builder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    App()
                }
            }
        }
    }
}

private const val APK_MIME = "application/vnd.android.package-archive"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: MainViewModel = viewModel()) {
    BackHandler(enabled = vm.page == 1 || (vm.page == 2 && !vm.building)) {
        vm.page = if (vm.page == 2) 1 else 0
    }
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        when (vm.page) {
                            0 -> "١ · اختيار الملف"
                            1 -> "٢ · إعدادات التطبيق"
                            else -> "٣ · البناء"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        }
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (vm.page) {
                0 -> PickPage(vm)
                1 -> SettingsPage(vm)
                else -> BuildPage(vm)
            }
        }
    }
}

// ───────────────────────── الصفحة 1 ─────────────────────────

@Composable
fun PickPage(vm: MainViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onSourcePicked(uri)
    }

    Text("ما نوع الملف الذي تريد تحويله إلى تطبيق؟", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceButton("ملف HTML", !vm.isZip, Modifier.weight(1f)) { vm.setZipMode(false) }
        ChoiceButton("ملف ZIP", vm.isZip, Modifier.weight(1f)) { vm.setZipMode(true) }
    }
    Text(
        if (vm.isZip) "ZIP يحتوي موقعك كاملاً (صفحات، صور، CSS، JS). سيُكتشف index.html تلقائياً."
        else "صفحة HTML واحدة. ضع CSS وJS داخلها ليعمل التطبيق بدون ملفات إضافية.",
        style = MaterialTheme.typography.bodyMedium
    )

    Button(
        onClick = { picker.launch(arrayOf("*/*")) },
        enabled = !vm.loadingSource,
        modifier = Modifier.fillMaxWidth().height(52.dp)
    ) { Text(if (vm.loadingSource) "جارٍ القراءة…" else "اختيار الملف من الهاتف") }

    if (vm.sourceReady) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("تم اختيار الملف", fontWeight = FontWeight.Bold)
                Text(vm.sourceName)
                Text(vm.sourceInfo, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    vm.sourceError?.let { ErrorText(it) }

    Spacer(Modifier.height(4.dp))
    Button(
        onClick = { vm.formError = null; vm.page = 1 },
        enabled = vm.sourceReady,
        modifier = Modifier.fillMaxWidth().height(52.dp)
    ) { Text("التالي") }
}

// ───────────────────────── الصفحة 2 ─────────────────────────

@Composable
fun SettingsPage(vm: MainViewModel) {
    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onIconPicked(uri)
    }

    // الأيقونة
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier.size(76.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            val preview = vm.iconPreview
            if (preview != null) {
                Image(preview, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text("أيقونة\nافتراضية", style = MaterialTheme.typography.labelSmall)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { iconPicker.launch(arrayOf("image/*")) }) { Text("اختيار أيقونة من الهاتف") }
            if (vm.iconUri != null) {
                OutlinedButton(onClick = { vm.clearIcon() }) { Text("إزالة الأيقونة") }
            }
        }
    }

    OutlinedTextField(
        value = vm.appName,
        onValueChange = { vm.updateName(it) },
        label = { Text("اسم التطبيق") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = vm.packageName,
        onValueChange = { vm.updatePackage(it) },
        label = { Text("اسم الحزمة (Package)") },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = vm.versionName,
            onValueChange = { vm.versionName = it },
            label = { Text("الإصدار") },
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = vm.versionCode,
            onValueChange = { v -> vm.versionCode = v.filter { it.isDigit() }.take(9) },
            label = { Text("رقم الإصدار") },
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
        )
    }
    if (vm.isZip) {
        OutlinedTextField(
            value = vm.startPage,
            onValueChange = { vm.startPage = it },
            label = { Text("الصفحة الرئيسية داخل ZIP") },
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            modifier = Modifier.fillMaxWidth()
        )
    }

    Text("اتجاه الشاشة", style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceButton("تلقائي", vm.orientation == "auto", Modifier.weight(1f)) { vm.orientation = "auto" }
        ChoiceButton("عمودي", vm.orientation == "portrait", Modifier.weight(1f)) { vm.orientation = "portrait" }
        ChoiceButton("أفقي", vm.orientation == "landscape", Modifier.weight(1f)) { vm.orientation = "landscape" }
    }

    SwitchRow("ملء الشاشة (إخفاء شريط الحالة)", vm.fullscreen) { vm.fullscreen = it }
    SwitchRow("السماح بالإنترنت", vm.internet) { vm.internet = it }
    SwitchRow("إبقاء الشاشة مضاءة", vm.keepScreenOn) { vm.keepScreenOn = it }

    vm.formError?.let { ErrorText(it) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.page = 0 }, modifier = Modifier.weight(1f).height(52.dp)) { Text("رجوع") }
        Button(onClick = { vm.startBuild() }, modifier = Modifier.weight(2f).height(52.dp)) { Text("بناء التطبيق") }
    }
}

// ───────────────────────── الصفحة 3 ─────────────────────────

@Composable
fun BuildPage(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(APK_MIME)) { uri ->
        val file = vm.resultFile
        if (uri != null && file != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        ctx.contentResolver.openOutputStream(uri)?.use { out ->
                            file.inputStream().use { it.copyTo(out) }
                        }
                        true
                    } catch (e: Exception) {
                        false
                    }
                }
                Toast.makeText(ctx, if (ok) "تم حفظ الملف" else "فشل الحفظ", Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (vm.building) {
        Text(vm.status, style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth())
        Text("${(vm.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
    }

    vm.error?.let { err ->
        Text("فشل البناء", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        ErrorText(err)
        Button(onClick = { vm.page = 1 }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("رجوع للإعدادات") }
    }

    val file = vm.resultFile
    if (file != null) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("✅ التطبيق جاهز", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(vm.appName)
                Text(vm.packageName, style = MaterialTheme.typography.bodySmall)
                Text(android.text.format.Formatter.formatFileSize(ctx, file.length()), style = MaterialTheme.typography.bodySmall)
            }
        }
        Button(onClick = { installApk(ctx, file) }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("تثبيت") }
        OutlinedButton(onClick = { saver.launch(file.name) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("حفظ الملف في الهاتف") }
        OutlinedButton(onClick = { shareApk(ctx, file) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("مشاركة") }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { vm.reset() }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("تحويل تطبيق جديد") }
    }
}

// ───────────────────────── عناصر مساعدة ─────────────────────────

@Composable
fun ChoiceButton(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, modifier = modifier) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(text) }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun ErrorText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

private fun apkUri(ctx: Context, file: File): Uri =
    FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)

private fun installApk(ctx: Context, file: File) {
    if (!ctx.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(
            ctx,
            "فعّل خيار «السماح من هذا المصدر» ثم ارجع واضغط تثبيت مرة أخرى",
            Toast.LENGTH_LONG
        ).show()
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return
    }
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(apkUri(ctx, file), APK_MIME)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    ctx.startActivity(intent)
}

private fun shareApk(ctx: Context, file: File) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(APK_MIME)
        .putExtra(Intent.EXTRA_STREAM, apkUri(ctx, file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "مشاركة التطبيق").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
