package com.htmlapk.builder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.zip.ZipFile

data class BuildSpec(
    val sourceFile: File,
    val isZip: Boolean,
    val zipRoot: String,
    val startPage: String,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val iconUri: Uri?,
    val orientation: String,
    val fullscreen: Boolean,
    val internet: Boolean,
    val keepScreenOn: Boolean,
)

/** يقرأ صورة من Uri مع تصغيرها لتجنب استهلاك الذاكرة. */
fun decodeBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSide && bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: throw IllegalArgumentException("تعذّرت قراءة صورة الأيقونة")
}

class ApkBuilder(private val context: Context) {

    fun build(spec: BuildSpec, onProgress: (Float, String) -> Unit): File {
        val work = File(context.cacheDir, "build").apply { deleteRecursively(); mkdirs() }
        try {
            // 1) القالب
            onProgress(0.05f, "قراءة القالب…")
            val templateFile = File(work, "template.apk")
            try {
                context.assets.open("template.apk").use { input ->
                    FileOutputStream(templateFile).use { input.copyTo(it) }
                }
            } catch (e: java.io.FileNotFoundException) {
                throw IllegalStateException(
                    "ملف القالب template.apk غير موجود داخل التطبيق. " +
                        "ابنِ المشروع عبر GitHub Actions (الملف build.yml) أو نفّذ خطوة بناء القالب أولاً."
                )
            }

            // 2) الأيقونة
            val icon: Bitmap? = spec.iconUri?.let {
                onProgress(0.10f, "تجهيز الأيقونة…")
                decodeBitmap(context, it, 512)
            }

            // 3) تجميع APK غير موقّع
            val unsigned = File(work, "unsigned.apk")
            AlignedZipWriter(BufferedOutputStream(FileOutputStream(unsigned))).use { writer ->
                onProgress(0.15f, "تعديل ملف المانيفست…")
                ZipFile(templateFile).use { tz ->
                    for (e in Collections.list(tz.entries())) {
                        val name = e.name
                        if (e.isDirectory || name.startsWith("META-INF/")) continue
                        when {
                            name == "AndroidManifest.xml" -> {
                                val bytes = tz.getInputStream(e).use { it.readBytes() }
                                val patched = AxmlPatcher.patch(
                                    bytes,
                                    mapOf(
                                        "com.htmlapk.template" to spec.packageName,
                                        "__APP_NAME__" to spec.appName,
                                        "__VERSION_NAME__" to spec.versionName,
                                    ),
                                    spec.versionCode
                                )
                                writer.addDeflated(name, patched)
                            }
                            name == "resources.arsc" -> {
                                val bytes = tz.getInputStream(e).use { it.readBytes() }
                                writer.addStored(name, bytes)
                            }
                            icon != null && name.startsWith("res/") && name.endsWith(".png") -> {
                                writer.addDeflated(name, scaleIcon(icon, iconSizeFor(name)))
                            }
                            else -> tz.getInputStream(e).use { writer.addDeflated(name, it) }
                        }
                    }
                }

                // 4) الإعدادات
                val cfg = JSONObject()
                    .put("startPage", spec.startPage)
                    .put("orientation", spec.orientation)
                    .put("fullscreen", spec.fullscreen)
                    .put("internet", spec.internet)
                    .put("keepScreenOn", spec.keepScreenOn)
                writer.addDeflated("assets/config.json", cfg.toString().toByteArray(Charsets.UTF_8))

                // 5) ملفات الموقع
                if (spec.isZip) {
                    ZipFile(spec.sourceFile).use { zf ->
                        val entries = Collections.list(zf.entries()).filter { !it.isDirectory }
                        val usable = entries.filter { e ->
                            val n = e.name
                            n.startsWith(spec.zipRoot) &&
                                !n.startsWith("__MACOSX/") &&
                                !n.endsWith(".DS_Store") &&
                                n.removePrefix(spec.zipRoot).split('/').none { it == ".." || it.isEmpty() }
                        }
                        if (usable.none { it.name.removePrefix(spec.zipRoot) == spec.startPage }) {
                            throw IllegalArgumentException("الصفحة الرئيسية «${spec.startPage}» غير موجودة داخل ملف ZIP")
                        }
                        usable.forEachIndexed { i, e ->
                            onProgress(0.25f + 0.55f * (i + 1) / usable.size, "نسخ الملفات… (${i + 1}/${usable.size})")
                            zf.getInputStream(e).use { writer.addDeflated("assets/www/" + e.name.removePrefix(spec.zipRoot), it) }
                        }
                    }
                } else {
                    onProgress(0.5f, "نسخ ملف HTML…")
                    spec.sourceFile.inputStream().use { writer.addDeflated("assets/www/index.html", it) }
                }
            }

            // 6) التوقيع
            onProgress(0.85f, "توقيع التطبيق…")
            val outDir = File(context.filesDir, "apks").apply { mkdirs() }
            outDir.listFiles()?.forEach { it.delete() }
            val safe = spec.appName.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").trim('_').ifEmpty { "app" }
            val out = File(outDir, "$safe.apk")
            Signer(context).sign(unsigned, out)

            onProgress(1f, "تم البناء بنجاح")
            return out
        } finally {
            work.deleteRecursively()
        }
    }

    private fun iconSizeFor(entryName: String): Int = when {
        "xxxhdpi" in entryName -> 192
        "xxhdpi" in entryName -> 144
        "xhdpi" in entryName -> 96
        "hdpi" in entryName -> 72
        "mdpi" in entryName -> 48
        else -> 192
    }

    private fun scaleIcon(src: Bitmap, px: Int): ByteArray {
        val side = minOf(src.width, src.height)
        val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(square, px, px, true)
        val bos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return bos.toByteArray()
    }
}
