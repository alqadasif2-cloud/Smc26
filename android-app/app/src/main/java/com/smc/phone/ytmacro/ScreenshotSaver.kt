package com.smc.phone.ytmacro

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ScreenshotSaver {

    private const val PREFS_NAME = "ytmacro_prefs"
    private const val KEY_CAPTURED_SHOTS = "captured_shots_json"
    private const val MAX_TRACKED_SHOTS = 30

    data class SavedShot(
        val name: String,
        val uri: String,
        val ts: Long
    )

    data class SaveResult(
        val name: String,
        val uri: String,
        val width: Int,
        val height: Int,
        val sizeBytes: Long
    )

    data class BitmapCheckResult(
        val ok: Boolean,
        val reason: String = ""
    )

    fun verifyBitmapIntegrity(bitmap: Bitmap?, requireLandscape: Boolean): BitmapCheckResult {
        if (bitmap == null || bitmap.isRecycled) {
            return BitmapCheckResult(false, "الصورة غير متوفرة")
        }
        val w = bitmap.width
        val h = bitmap.height
        if (w < 200 || h < 200) {
            return BitmapCheckResult(false, "أبعاد الصورة غير صالحة (${w}×${h})")
        }
        if (requireLandscape && w <= h) {
            return BitmapCheckResult(false, "الصورة ليست بالوضع العريض المطلوب (${w}×${h})")
        }

        // فحص عينة شبكية 10×10 للتأكد أن الشاشة ليست فارغة أو سوداء بالكامل
        val gridCols = 10
        val gridRows = 10
        var minLum = 255
        var maxLum = 0
        var nonDarkCount = 0
        val startX = (w * 0.12f).toInt().coerceIn(0, w - 1)
        val endX = (w * 0.88f).toInt().coerceIn(startX + 1, w)
        val startY = (h * 0.12f).toInt().coerceIn(0, h - 1)
        val endY = (h * 0.88f).toInt().coerceIn(startY + 1, h)
        val stepX = ((endX - startX) / gridCols).coerceAtLeast(1)
        val stepY = ((endY - startY) / gridRows).coerceAtLeast(1)

        var x = startX
        while (x < endX) {
            var y = startY
            while (y < endY) {
                val px = bitmap.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val lum = (r * 30 + g * 59 + b * 11) / 100
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
                if (lum > 14) nonDarkCount++
                y += stepY
            }
            x += stepX
        }

        if (nonDarkCount < 4 || (maxLum - minLum) < 8) {
            return BitmapCheckResult(false, "اللقطة فارغة أو داكنة بدون محتوى فيديو ظاهر")
        }

        return BitmapCheckResult(true)
    }

    fun saveAndVerify(
        context: Context,
        bitmap: Bitmap,
        customLabel: String? = null,
        requireLandscape: Boolean = false
    ): SaveResult? {
        val check = verifyBitmapIntegrity(bitmap, requireLandscape)
        if (!check.ok) return null

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val safeLabel = sanitizeLabel(customLabel)
        val fileName = if (safeLabel.isNotEmpty()) {
            "YTMacro_${safeLabel}_$stamp.png"
        } else {
            "YTMacro_$stamp.png"
        }

        val savedUri: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveWithMediaStore(context, bitmap, fileName)
                ?: saveWithMediaStoreFallback(context, bitmap, fileName)
        } else {
            saveLegacy(context, bitmap, fileName)
        } ?: return null

        val verifiedBytes = verifySavedImageOnStorage(context, savedUri, bitmap.width, bitmap.height)
        if (verifiedBytes <= 0L) {
            deleteBrokenUri(context, savedUri)
            return null
        }

        recordShot(context, fileName, savedUri)
        return SaveResult(
            name = fileName,
            uri = savedUri.toString(),
            width = bitmap.width,
            height = bitmap.height,
            sizeBytes = verifiedBytes
        )
    }

    fun save(context: Context, bitmap: Bitmap, customLabel: String? = null): String? {
        return saveAndVerify(context, bitmap, customLabel, requireLandscape = false)?.name
    }

    fun getCapturedShots(context: Context): List<SavedShot> {
        val out = mutableListOf<SavedShot>()
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_CAPTURED_SHOTS, null)
            if (!raw.isNullOrBlank()) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    val uriStr = o.optString("uri", "").trim()
                    val ts = o.optLong("ts", 0L)
                    if (uriStr.isNotEmpty() && isUriReadable(context, uriStr)) {
                        out.add(SavedShot(name.ifEmpty { "YTMacro_${i + 1}.png" }, uriStr, ts))
                    }
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun syncFromMediaStoreIfEmpty(context: Context): List<SavedShot> {
        val existing = getCapturedShots(context)
        if (existing.isNotEmpty()) return existing
        val found = mutableListOf<SavedShot>()
        try {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_ADDED
            )
            val selection = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("YTMacro_%")
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                while (cursor.moveToNext() && found.size < 15) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "YTMacro.png"
                    val ts = cursor.getLong(dateCol) * 1000L
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    found.add(SavedShot(name, uri.toString(), ts))
                }
            }
        } catch (_: Exception) {
        }
        return found
    }

    fun clearCapturedShots(context: Context) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_CAPTURED_SHOTS)
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun recordShot(context: Context, name: String, uri: Uri) {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = try {
                JSONArray(prefs.getString(KEY_CAPTURED_SHOTS, "[]") ?: "[]")
            } catch (_: Exception) {
                JSONArray()
            }
            val next = JSONArray()
            next.put(JSONObject().apply {
                put("name", name)
                put("uri", uri.toString())
                put("ts", System.currentTimeMillis())
            })
            val uriStr = uri.toString()
            for (i in 0 until existing.length()) {
                if (next.length() >= MAX_TRACKED_SHOTS) break
                val item = existing.optJSONObject(i) ?: continue
                if (item.optString("uri") != uriStr) {
                    next.put(item)
                }
            }
            prefs.edit().putString(KEY_CAPTURED_SHOTS, next.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun isUriReadable(context: Context, uriStr: String): Boolean {
        return try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file") {
                val p = uri.path
                !p.isNullOrBlank() && File(p).exists()
            } else {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun sanitizeLabel(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .take(40)
    }

    private fun buildMediaValues(
        fileName: String,
        bitmap: Bitmap,
        relativePath: String
    ): ContentValues {
        val nowMs = System.currentTimeMillis()
        val nowSec = nowMs / 1000L
        return ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.WIDTH, bitmap.width)
            put(MediaStore.Images.Media.HEIGHT, bitmap.height)
            put(MediaStore.Images.Media.DATE_ADDED, nowSec)
            put(MediaStore.Images.Media.DATE_MODIFIED, nowSec)
            put(MediaStore.Images.Media.DATE_TAKEN, nowMs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
    }

    private fun verifySavedImageOnStorage(
        context: Context,
        uri: Uri,
        expectedW: Int,
        expectedH: Int
    ): Long {
        return try {
            val sizeBytes: Long = if (uri.scheme == "file") {
                val f = uri.path?.let { File(it) }
                if (f != null && f.exists() && f.isFile) f.length() else 0L
            } else {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    val len = afd.length
                    if (len > 0L) len
                    else context.contentResolver.openInputStream(uri)?.use { it.readBytes().size.toLong() } ?: 0L
                } ?: 0L
            }
            if (sizeBytes < 1024L) return 0L

            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (uri.scheme == "file") {
                BitmapFactory.decodeFile(uri.path, opts)
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }
            if (opts.outWidth == expectedW && opts.outHeight == expectedH && opts.outWidth > 0 && opts.outHeight > 0) {
                sizeBytes
            } else {
                0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun deleteBrokenUri(context: Context, uri: Uri) {
        try {
            if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            } else {
                context.contentResolver.delete(uri, null, null)
            }
        } catch (_: Exception) {
        }
    }

    private fun saveWithMediaStore(context: Context, bitmap: Bitmap, fileName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_PICTURES}/${Environment.DIRECTORY_SCREENSHOTS}"
        val values = buildMediaValues(fileName, bitmap, relativePath)

        val uri = try {
            resolver.insert(collection, values)
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IllegalStateException("PNG compression failed")
                }
                out.flush()
            } ?: throw IllegalStateException("Failed to open output stream")

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            resolver.notifyChange(uri, null)
            uri
        } catch (_: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            null
        }
    }

    private fun saveWithMediaStoreFallback(context: Context, bitmap: Bitmap, fileName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = buildMediaValues(fileName, bitmap, Environment.DIRECTORY_PICTURES)
        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IllegalStateException("PNG compression failed")
                }
                out.flush()
            } ?: throw IllegalStateException("Failed to open output stream")

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            resolver.notifyChange(uri, null)
            uri
        } catch (_: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, bitmap: Bitmap, fileName: String): Uri? {
        return try {
            val publicPictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val dir = File(publicPictures, "Screenshots")
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val targetDir = if (dir.exists() && dir.canWrite()) dir else publicPictures
            if (!targetDir.exists()) targetDir.mkdirs()

            val file = File(targetDir, fileName)
            FileOutputStream(file).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IllegalStateException("PNG compression failed")
                }
                out.flush()
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf("image/png"),
                null
            )
            Uri.fromFile(file)
        } catch (_: Exception) {
            null
        }
    }
}
