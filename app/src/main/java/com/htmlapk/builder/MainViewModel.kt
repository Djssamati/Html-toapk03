package com.htmlapk.builder

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.zip.ZipFile
import kotlin.random.Random

internal class SourceInfo(val file: File, val name: String, val size: Long, val root: String, val start: String)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    // الصفحة الحالية: 0 اختيار الملف، 1 الإعدادات، 2 البناء
    var page by mutableIntStateOf(0)

    // الصفحة 1
    var isZip by mutableStateOf(false)
    var sourceName by mutableStateOf("")
    var sourceInfo by mutableStateOf("")
    var sourceError by mutableStateOf<String?>(null)
    var sourceReady by mutableStateOf(false)
    var loadingSource by mutableStateOf(false)
    private var sourceFile: File? = null
    private var zipRoot = ""

    // الصفحة 2
    var appName by mutableStateOf("")
    var packageName by mutableStateOf("")
    var versionName by mutableStateOf("1.0")
    var versionCode by mutableStateOf("1")
    var orientation by mutableStateOf("auto")
    var fullscreen by mutableStateOf(false)
    var internet by mutableStateOf(true)
    var keepScreenOn by mutableStateOf(false)
    var startPage by mutableStateOf("index.html")
    var iconUri by mutableStateOf<Uri?>(null)
    var iconPreview by mutableStateOf<ImageBitmap?>(null)
    var formError by mutableStateOf<String?>(null)
    private var packageEdited = false
    private val randomSuffix = (1000 + Random.nextInt(9000)).toString()

    // الصفحة 3
    var building by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    var status by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var resultFile by mutableStateOf<File?>(null)

    private val ctx get() = getApplication<Application>()

    fun setZipMode(zip: Boolean) {
        if (zip == isZip) return
        isZip = zip
        sourceFile = null
        sourceReady = false
        sourceName = ""
        sourceInfo = ""
        sourceError = null
    }

    fun onSourcePicked(uri: Uri) {
        viewModelScope.launch {
            loadingSource = true
            sourceError = null
            sourceReady = false
            try {
                val info = withContext(Dispatchers.IO) { prepareSource(uri, isZip) }
                sourceFile = info.file
                sourceName = info.name
                sourceInfo = Formatter.formatFileSize(ctx, info.size)
                zipRoot = info.root
                startPage = info.start
                val base = info.name.substringBeforeLast('.')
                if (appName.isBlank()) updateName(base)
                sourceReady = true
            } catch (e: Exception) {
                sourceError = e.message ?: "تعذّرت قراءة الملف"
            }
            loadingSource = false
        }
    }

    private fun prepareSource(uri: Uri, zip: Boolean): SourceInfo {
        var name = "file"
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: name
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        if (!zip && ext.isNotEmpty() && ext !in listOf("html", "htm")) {
            throw IllegalArgumentException("اخترت نوع HTML، لكن الملف المحدد «$name» ليس صفحة HTML")
        }
        if (zip && ext.isNotEmpty() && ext != "zip") {
            throw IllegalArgumentException("اخترت نوع ZIP، لكن الملف المحدد «$name» ليس ZIP")
        }

        val dir = File(ctx.cacheDir, "source").apply { deleteRecursively(); mkdirs() }
        val dest = File(dir, if (zip) "source.zip" else "source.html")
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { input.copyTo(it) }
        } ?: throw IllegalArgumentException("تعذّر فتح الملف")

        if (!zip) {
            return SourceInfo(dest, name, dest.length(), "", "index.html")
        }

        val zf = try {
            ZipFile(dest)
        } catch (e: Exception) {
            throw IllegalArgumentException("الملف ليس ZIP صالحاً")
        }
        return zf.use {
            val names = Collections.list(it.entries())
                .filter { e -> !e.isDirectory }
                .map { e -> e.name }
                .filter { n -> !n.startsWith("__MACOSX/") && !n.endsWith(".DS_Store") }
            if (names.isEmpty()) throw IllegalArgumentException("ملف ZIP فارغ")
            fun depth(n: String) = n.count { ch -> ch == '/' }
            val best = names.filter { n -> n.substringAfterLast('/').equals("index.html", true) }.minByOrNull(::depth)
                ?: names.filter { n -> n.lowercase().let { l -> l.endsWith(".html") || l.endsWith(".htm") } }
                    .minByOrNull(::depth)
                ?: throw IllegalArgumentException("لا يوجد أي ملف HTML داخل ملف ZIP")
            val dirPart = best.substringBeforeLast('/', "")
            val root = if (dirPart.isEmpty()) "" else "$dirPart/"
            SourceInfo(dest, name, dest.length(), root, best.removePrefix(root))
        }
    }

    fun onIconPicked(uri: Uri) {
        viewModelScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) { decodeBitmap(ctx, uri, 256) }
                iconUri = uri
                iconPreview = bmp.asImageBitmap()
            } catch (e: Exception) {
                formError = e.message ?: "تعذّرت قراءة الأيقونة"
            }
        }
    }

    fun clearIcon() {
        iconUri = null
        iconPreview = null
    }

    fun updateName(value: String) {
        appName = value
        if (!packageEdited) packageName = suggestPackage(value)
    }

    fun updatePackage(value: String) {
        packageEdited = true
        packageName = value.trim()
    }

    private fun suggestPackage(name: String): String {
        val latin = name.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        val seg = when {
            latin.isEmpty() -> "app$randomSuffix"
            latin[0].isDigit() -> "app$latin"
            else -> latin
        }.take(24)
        return "com.app.$seg"
    }

    private fun validate(): String? {
        if (appName.isBlank()) return "اكتب اسم التطبيق"
        if (appName.length > 40) return "اسم التطبيق طويل (الحد 40 حرفاً)"
        val pkg = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
        if (!pkg.matches(packageName)) return "اسم الحزمة غير صالح. مثال: com.app.mygame"
        if (packageName == "com.htmlapk.builder") return "اسم الحزمة هذا مستخدم لتطبيق المحوّل نفسه"
        if (versionName.isBlank() || versionName.length > 20) return "اسم الإصدار غير صالح"
        val vc = versionCode.toIntOrNull()
        if (vc == null || vc < 1) return "رقم الإصدار يجب أن يكون عدداً صحيحاً ≥ 1"
        if (isZip && startPage.isBlank()) return "اكتب الصفحة الرئيسية داخل ZIP"
        return null
    }

    fun startBuild() {
        val err = validate()
        if (err != null) {
            formError = err
            return
        }
        formError = null
        val file = sourceFile ?: return
        val spec = BuildSpec(
            sourceFile = file,
            isZip = isZip,
            zipRoot = zipRoot,
            startPage = if (isZip) startPage.trim().trimStart('/') else "index.html",
            appName = appName.trim(),
            packageName = packageName,
            versionName = versionName.trim(),
            versionCode = versionCode.toInt(),
            iconUri = iconUri,
            orientation = orientation,
            fullscreen = fullscreen,
            internet = internet,
            keepScreenOn = keepScreenOn,
        )
        page = 2
        building = true
        error = null
        resultFile = null
        progress = 0f
        status = "بدء البناء…"
        viewModelScope.launch {
            try {
                val out = withContext(Dispatchers.IO) {
                    ApkBuilder(ctx).build(spec) { p, m ->
                        progress = p
                        status = m
                    }
                }
                resultFile = out
            } catch (e: Throwable) {
                error = e.message ?: e.javaClass.simpleName
            }
            building = false
        }
    }

    fun reset() {
        page = 0
        sourceFile = null
        sourceReady = false
        sourceName = ""
        sourceInfo = ""
        sourceError = null
        appName = ""
        packageName = ""
        packageEdited = false
        versionName = "1.0"
        versionCode = "1"
        orientation = "auto"
        fullscreen = false
        internet = true
        keepScreenOn = false
        startPage = "index.html"
        clearIcon()
        formError = null
        error = null
        resultFile = null
        progress = 0f
    }
}
